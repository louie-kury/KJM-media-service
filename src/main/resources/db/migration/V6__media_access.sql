-- Stop attachment writers while upgrading. Inspect the preflight error before enabling V6.
SET @v6_has_attachment = EXISTS (
    SELECT 1 FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'media_attachment'
);

SET @v6_sql = IF(@v6_has_attachment, '
    SELECT EXISTS (
        SELECT media_id FROM media_attachment GROUP BY media_id HAVING COUNT(*) > 1
    ), EXISTS (
        SELECT 1 FROM media_attachment WHERE target_type IS NULL
        OR CAST(target_type AS BINARY) NOT IN (''PROFILE'', ''POST'', ''PET'', ''CONSULTATION'')
    ) INTO @v6_multiple_targets, @v6_invalid_target', 'SELECT 0, 0 INTO @v6_multiple_targets, @v6_invalid_target');
SET @v6_multiple_targets = NULL;
SET @v6_invalid_target = NULL;
PREPARE v6_statement FROM @v6_sql;
EXECUTE v6_statement;
DEALLOCATE PREPARE v6_statement;

SELECT COUNT(*), COUNT(CASE WHEN NON_UNIQUE = 0 AND SEQ_IN_INDEX = 1 AND COLUMN_NAME = 'media_id' THEN 1 END)
INTO @v6_index_columns, @v6_valid_index
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'media_attachment' AND INDEX_NAME = 'uk_attachment_media';

-- MySQL prints character-set introducers and escaped quotes in CHECK_CLAUSE.
-- Match the complete, case-sensitive expression; leave unfamiliar definitions to the operator.
-- Explicit ASCII literals keep newly written CHECK metadata independent of the migration client's charset.
SET @v6_typed_values = '(_ascii''PROFILE'',_ascii''POST'',_ascii''PET'',_ascii''CONSULTATION'')';
SET @v6_values = REPLACE(@v6_typed_values, '_ascii', '');
SET @v6_target_check = COALESCE((
    SELECT CASE
        WHEN tc.TABLE_NAME <> 'media_attachment' OR tc.ENFORCED <> 'YES' THEN 'incompatible'
        ELSE CASE CAST(REGEXP_REPLACE(
            REPLACE(cc.CHECK_CLAUSE, CHAR(92, 39), CHAR(39)),
            '(?<=[(,])_(ascii|binary|latin1|utf8|utf8mb3|utf8mb4)(?='')', '', 1, 0, 'c'
        ) AS BINARY)
            WHEN CONCAT('(`target_type` in ', @v6_values, ')') THEN 'legacy'
            WHEN CONCAT('(cast(`target_type` as char charset binary) in ', @v6_values, ')') THEN 'strict'
            ELSE 'incompatible'
        END
    END
    FROM information_schema.TABLE_CONSTRAINTS tc
    JOIN information_schema.CHECK_CONSTRAINTS cc
        ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA AND cc.CONSTRAINT_NAME = tc.CONSTRAINT_NAME
    WHERE tc.CONSTRAINT_SCHEMA = DATABASE() AND tc.CONSTRAINT_TYPE = 'CHECK'
        AND tc.CONSTRAINT_NAME = 'chk_attachment_target'
), 'missing');
SET @v6_check_ddl = CONCAT('CONSTRAINT chk_attachment_target CHECK (CAST(target_type AS BINARY) IN ',
    @v6_typed_values, ')');

SELECT COUNT(*), COUNT(CASE WHEN COLUMN_TYPE = 'datetime(6)' AND IS_NULLABLE = 'YES' THEN 1 END)
INTO @v6_has_abandoned, @v6_valid_abandoned
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'media' AND COLUMN_NAME = 'abandoned_at';

SET @v6_error = CASE
    WHEN NOT EXISTS (
        SELECT 1 FROM information_schema.TABLE_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE()
        AND TABLE_NAME = 'media' AND CONSTRAINT_NAME = 'fk_media_upload_job' AND CONSTRAINT_TYPE = 'FOREIGN KEY'
    ) THEN 'V6 requires the V5 media schema'
    WHEN @v6_multiple_targets IS NULL OR @v6_multiple_targets <> 0 THEN 'V6 requires one attachment per media'
    WHEN @v6_invalid_target IS NULL OR @v6_invalid_target <> 0 THEN 'V6 found an unsupported attachment target type'
    WHEN @v6_target_check = 'incompatible' THEN 'V6 found an incompatible chk_attachment_target'
    WHEN @v6_index_columns <> @v6_valid_index THEN 'V6 found an incompatible uk_attachment_media index'
    WHEN @v6_has_abandoned <> @v6_valid_abandoned THEN 'V6 found an incompatible abandoned_at column'
    ELSE NULL
END;
-- UUID_TO_BIN raises a SQL error for the diagnostic string. Each DDL also checks the preflight.
SELECT @v6_error AS v6_preflight_error;
SELECT UUID_TO_BIN(@v6_error) AS v6_preflight_assertion;

SET @v6_sql = CASE
    WHEN @v6_error IS NOT NULL THEN 'DO 0'
    WHEN NOT @v6_has_attachment THEN CONCAT('
        CREATE TABLE media_attachment (
            id BIGINT NOT NULL AUTO_INCREMENT,
            uuid CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
            media_id BIGINT NOT NULL,
            target_type VARCHAR(30) NOT NULL,
            target_uuid CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
            created_at DATETIME(6) NOT NULL,
            PRIMARY KEY (id),
            UNIQUE KEY uk_attachment_uuid (uuid),
            UNIQUE KEY uk_attachment_media (media_id),
            KEY idx_attachment_target (target_type, target_uuid),
            CONSTRAINT fk_attachment_media FOREIGN KEY (media_id) REFERENCES media (id),
            ', @v6_check_ddl, '
        ) ENGINE=InnoDB')
    WHEN @v6_index_columns = 0 OR @v6_target_check <> 'strict' THEN CONCAT(
        'ALTER TABLE media_attachment ', CONCAT_WS(', ',
            IF(@v6_index_columns = 0, 'ADD UNIQUE KEY uk_attachment_media (media_id)', NULL),
            IF(@v6_target_check = 'legacy', 'DROP CHECK chk_attachment_target', NULL),
            IF(@v6_target_check <> 'strict', CONCAT('ADD ', @v6_check_ddl), NULL)
        )
    )
    ELSE 'DO 0'
END;
PREPARE v6_statement FROM @v6_sql;
EXECUTE v6_statement;
DEALLOCATE PREPARE v6_statement;

SET @v6_sql = IF(@v6_error IS NULL AND @v6_has_abandoned = 0 AND EXISTS (
    SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'media_attachment' AND INDEX_NAME = 'uk_attachment_media'
    AND NON_UNIQUE = 0 AND COLUMN_NAME = 'media_id'
) AND EXISTS (
    SELECT 1 FROM information_schema.TABLE_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE()
    AND TABLE_NAME = 'media_attachment' AND CONSTRAINT_NAME = 'chk_attachment_target'
    AND CONSTRAINT_TYPE = 'CHECK' AND ENFORCED = 'YES'
), 'ALTER TABLE media ADD COLUMN abandoned_at DATETIME(6) NULL', 'DO 0');
PREPARE v6_statement FROM @v6_sql;
EXECUTE v6_statement;
DEALLOCATE PREPARE v6_statement;

-- V5 DDL statements commit individually. Classify known schemas before changing either table.
SELECT COUNT(*), COUNT(CASE WHEN
    (COLUMN_NAME = 'idempotency_key' AND COLUMN_TYPE = 'varbinary(128)' AND IS_NULLABLE = 'YES')
    OR (COLUMN_NAME = 'storage_rejected' AND DATA_TYPE = 'tinyint' AND IS_NULLABLE = 'NO' AND COLUMN_DEFAULT = '0')
    THEN 1 END)
INTO @v5_upload_columns, @v5_upload_valid_columns
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'upload_job'
  AND COLUMN_NAME IN ('idempotency_key', 'storage_rejected');

SELECT COUNT(*), COUNT(CASE WHEN
    (CONSTRAINT_NAME = 'uk_upload_job_request' AND CONSTRAINT_TYPE = 'UNIQUE')
    OR (CONSTRAINT_TYPE = 'CHECK' AND ENFORCED = 'YES'
        AND CONSTRAINT_NAME IN ('chk_upload_job_request', 'chk_upload_job_rejection'))
    THEN 1 END)
INTO @v5_upload_constraints, @v5_upload_valid_constraints
FROM information_schema.TABLE_CONSTRAINTS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'upload_job'
  AND CONSTRAINT_NAME IN ('uk_upload_job_request', 'chk_upload_job_request', 'chk_upload_job_rejection');

SET @v5_upload_state = CASE
    WHEN NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'upload_job'
          AND COLUMN_NAME = 'checksum_sha256' AND COLUMN_TYPE = 'varbinary(32)'
    ) THEN 'unsupported'
    WHEN @v5_upload_columns = 0 AND @v5_upload_constraints = 0 THEN 'v4'
    WHEN @v5_upload_valid_columns = 2 AND @v5_upload_valid_constraints = 3 THEN 'v5'
    ELSE 'unsupported'
END;

SELECT COUNT(*), COUNT(CASE WHEN
    (COLUMN_NAME = 'upload_job_uuid' AND COLUMN_TYPE = 'binary(16)')
    OR (COLUMN_NAME = 'media_usage' AND COLUMN_TYPE = 'varchar(32)')
    THEN 1 END),
    COUNT(CASE WHEN IS_NULLABLE = 'YES' THEN 1 END)
INTO @v5_media_columns, @v5_media_valid_columns, @v5_media_nullable_columns
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'media'
  AND COLUMN_NAME IN ('upload_job_uuid', 'media_usage');

SELECT COUNT(*), COUNT(CASE WHEN
    (CONSTRAINT_NAME = 'uk_media_upload_job' AND CONSTRAINT_TYPE = 'UNIQUE')
    OR (CONSTRAINT_NAME = 'fk_media_upload_job' AND CONSTRAINT_TYPE = 'FOREIGN KEY')
    OR (CONSTRAINT_NAME = 'chk_media_file_size' AND CONSTRAINT_TYPE = 'CHECK' AND ENFORCED = 'YES')
    THEN 1 END)
INTO @v5_media_constraints, @v5_media_valid_constraints
FROM information_schema.TABLE_CONSTRAINTS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'media'
  AND CONSTRAINT_NAME IN ('uk_media_upload_job', 'fk_media_upload_job', 'chk_media_file_size');

SET @v5_media_key_type = (
    SELECT COLUMN_TYPE FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'media'
      AND COLUMN_NAME = 'object_key' AND IS_NULLABLE = 'NO'
);
SET @v5_media_state = CASE
    WHEN NOT EXISTS (
        SELECT 1 FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'media'
    ) THEN 'fresh'
    WHEN NOT EXISTS (
        SELECT 1 FROM information_schema.TABLES
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'media' AND ENGINE = 'InnoDB'
    ) THEN 'unsupported'
    WHEN @v5_media_key_type = 'varchar(500)' AND @v5_media_columns = 0 AND @v5_media_constraints = 0 THEN 'legacy'
    WHEN @v5_media_key_type = 'varbinary(1024)' AND @v5_media_valid_columns = 2
      AND @v5_media_valid_constraints = 3 AND (
          @v5_media_nullable_columns = 0 OR (@v5_media_nullable_columns = 2 AND EXISTS (
              SELECT 1 FROM information_schema.TABLE_CONSTRAINTS
              WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'media'
                AND CONSTRAINT_NAME = 'chk_media_upload_identity' AND CONSTRAINT_TYPE = 'CHECK' AND ENFORCED = 'YES'
          ))
      ) THEN 'v5'
    ELSE 'unsupported'
END;

-- Only query existing legacy rows. Compare raw bytes before converting the key to VARBINARY.
SET @v5_unsafe_keys = NULL, @v5_invalid_sizes = NULL;
SET @v5_sql = IF(@v5_upload_state <> 'unsupported' AND @v5_media_state = 'legacy', '
    SELECT COUNT(CASE WHEN OCTET_LENGTH(object_key) > 1024
                      OR CAST(object_key AS BINARY) <> CAST(CONVERT(object_key USING utf8mb4) AS BINARY)
                      THEN 1 END),
           COUNT(CASE WHEN file_size IS NULL OR file_size <= 0 THEN 1 END)
    INTO @v5_unsafe_keys, @v5_invalid_sizes
    FROM media', 'SELECT 0, 0 INTO @v5_unsafe_keys, @v5_invalid_sizes');
PREPARE v5_statement FROM @v5_sql;
EXECUTE v5_statement;
DEALLOCATE PREPARE v5_statement;

SET @v5_error = CASE
    WHEN @v5_upload_state = 'unsupported' THEN 'V5: unsupported upload_job schema'
    WHEN @v5_media_state = 'unsupported' THEN 'V5: unsupported media schema'
    WHEN @v5_unsafe_keys IS NULL OR @v5_invalid_sizes IS NULL THEN 'V5: legacy media preflight failed'
    WHEN @v5_unsafe_keys > 0 THEN 'V5: legacy object keys exceed 1024 bytes or have incompatible encoding'
    WHEN @v5_invalid_sizes > 0 THEN 'V5: legacy media contains nonpositive file_size'
    ELSE NULL
END;

-- MySQL disallows conditional SIGNAL without a routine. NULL succeeds, an error string raises an SQL error.
-- The DDL branches also check @v5_error in case the client continues after that SQL error.
SELECT @v5_error AS v5_preflight_error;
SELECT UUID_TO_BIN(@v5_error) AS v5_preflight_assertion;

SET @v5_sql = IF(@v5_error IS NULL AND @v5_upload_state = 'v4', '
    ALTER TABLE upload_job
        ADD COLUMN idempotency_key VARBINARY(128) NULL,
        ADD COLUMN storage_rejected BOOLEAN NOT NULL DEFAULT FALSE,
        ADD CONSTRAINT uk_upload_job_request UNIQUE (uploader_uuid, idempotency_key),
        ADD CONSTRAINT chk_upload_job_request CHECK (
            idempotency_key IS NULL OR (
                OCTET_LENGTH(idempotency_key) > 0
                AND NOT REGEXP_LIKE(CONVERT(idempotency_key USING latin1), ''[^A-Za-z0-9._-]'', ''c'')
                AND checksum_sha256 IS NOT NULL
            )
        ),
        ADD CONSTRAINT chk_upload_job_rejection CHECK (
            storage_rejected = FALSE
            OR (storage_rejected = TRUE AND idempotency_key IS NOT NULL AND CAST(status AS BINARY) = ''PREPARED'')
        )', 'DO 0');
PREPARE v5_statement FROM @v5_sql;
EXECUTE v5_statement;
DEALLOCATE PREPARE v5_statement;

SET @v5_error = CASE
    WHEN @v5_error IS NOT NULL THEN @v5_error
    WHEN NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'upload_job' AND COLUMN_NAME = 'storage_rejected'
    ) THEN 'V5: upload_job upgrade incomplete'
    ELSE NULL
END;

SET @v5_sql = CASE
    WHEN @v5_error IS NOT NULL THEN 'DO 0'
    WHEN @v5_media_state = 'fresh' THEN '
        CREATE TABLE media (
            id BIGINT NOT NULL AUTO_INCREMENT,
            uuid CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
            uploader_uuid CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
            upload_job_uuid BINARY(16) NOT NULL,
            object_key VARBINARY(1024) NOT NULL,
            media_usage VARCHAR(32) NOT NULL,
            file_name VARCHAR(255) CHARACTER SET utf8mb4 NOT NULL,
            content_type VARCHAR(100) NOT NULL,
            file_size BIGINT NOT NULL,
            created_at DATETIME(6) NOT NULL,
            updated_at DATETIME(6) NOT NULL,
            deleted_at DATETIME(6) NULL,
            PRIMARY KEY (id),
            UNIQUE KEY uk_media_uuid (uuid),
            UNIQUE KEY uk_media_upload_job (upload_job_uuid),
            UNIQUE KEY uk_media_object (object_key),
            KEY idx_media_uploader_created (uploader_uuid, created_at),
            CONSTRAINT fk_media_upload_job FOREIGN KEY (upload_job_uuid) REFERENCES upload_job (job_uuid),
            CONSTRAINT chk_media_file_size CHECK (file_size > 0)
        ) ENGINE=InnoDB'
    WHEN @v5_media_state = 'legacy' THEN '
        ALTER TABLE media
            ADD COLUMN upload_job_uuid BINARY(16) NULL,
            ADD COLUMN media_usage VARCHAR(32) NULL,
            MODIFY COLUMN file_name VARCHAR(255) CHARACTER SET utf8mb4 NOT NULL,
            MODIFY COLUMN object_key VARBINARY(1024) NOT NULL,
            MODIFY COLUMN created_at DATETIME(6) NOT NULL,
            MODIFY COLUMN updated_at DATETIME(6) NOT NULL,
            MODIFY COLUMN deleted_at DATETIME(6) NULL,
            ADD UNIQUE KEY uk_media_upload_job (upload_job_uuid),
            ADD CONSTRAINT fk_media_upload_job FOREIGN KEY (upload_job_uuid) REFERENCES upload_job (job_uuid),
            ADD CONSTRAINT chk_media_file_size CHECK (file_size > 0),
            ADD CONSTRAINT chk_media_upload_identity CHECK ((upload_job_uuid IS NULL) = (media_usage IS NULL))'
    ELSE 'DO 0'
END;
PREPARE v5_statement FROM @v5_sql;
EXECUTE v5_statement;
DEALLOCATE PREPARE v5_statement;

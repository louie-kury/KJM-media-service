-- Apply to svc_media after 02-apply.sql and 03-verify.sql, before rolling out the compatible binary.
-- This additive ALTER is atomic in InnoDB. Run without --force. A complete migration can be run again.
SET @direct_schema = DATABASE();
SELECT COUNT(*), COUNT(CASE WHEN TABLE_NAME = 'direct_upload_session'
        AND TABLE_COMMENT = 'KJM media V1 initial schema' THEN 1 END)
INTO @direct_tables, @direct_known_session
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = @direct_schema AND ENGINE = 'InnoDB'
    AND TABLE_NAME IN ('media', 'media_attachment', 'outbox', 'direct_upload_session');

SELECT COUNT(*), COUNT(CASE WHEN COLUMN_NAME IN (
    'object_key', 'cleanup_state', 'cleanup_failures', 'cleanup_next_at', 'cleanup_token', 'cleanup_due_at'
) THEN 1 END), COUNT(CASE WHEN
    (COLUMN_NAME = 'object_key' AND COLUMN_TYPE = 'varbinary(1024)' AND IS_NULLABLE = 'YES')
    OR (COLUMN_NAME = 'cleanup_state' AND COLUMN_TYPE = 'varchar(8)' AND COLLATION_NAME = 'ascii_bin'
        AND IS_NULLABLE = 'YES')
    OR (COLUMN_NAME = 'cleanup_failures' AND COLUMN_TYPE = 'tinyint unsigned' AND IS_NULLABLE = 'NO'
        AND COLUMN_DEFAULT = '0')
    OR (COLUMN_NAME = 'cleanup_next_at' AND COLUMN_TYPE = 'datetime(6)' AND IS_NULLABLE = 'YES')
    OR (COLUMN_NAME = 'cleanup_token' AND COLUMN_TYPE = 'binary(16)' AND IS_NULLABLE = 'YES')
    OR (COLUMN_NAME = 'cleanup_due_at' AND COLUMN_TYPE = 'datetime(6)' AND EXTRA = 'VIRTUAL GENERATED')
THEN 1 END)
INTO @direct_session_columns, @direct_added_columns, @direct_valid_columns
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = @direct_schema AND TABLE_NAME = 'direct_upload_session';

WITH direct_indexes AS (
    SELECT INDEX_NAME, NON_UNIQUE,
        GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS column_names,
        COUNT(SUB_PART) AS prefix_columns,
        MIN(IS_VISIBLE) AS visible
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = @direct_schema AND TABLE_NAME = 'direct_upload_session'
        AND INDEX_NAME IN ('uk_direct_upload_object_key', 'idx_direct_upload_cleanup')
    GROUP BY INDEX_NAME, NON_UNIQUE
)
SELECT COUNT(*), COUNT(CASE WHEN prefix_columns = 0 AND visible = 'YES' AND (
    (INDEX_NAME = 'uk_direct_upload_object_key' AND NON_UNIQUE = 0 AND column_names = 'object_key')
    OR (INDEX_NAME = 'idx_direct_upload_cleanup' AND NON_UNIQUE = 1
        AND column_names = 'cleanup_state,cleanup_due_at,upload_uuid')
) THEN 1 END)
INTO @direct_added_indexes, @direct_valid_indexes
FROM direct_indexes;

SELECT COUNT(CASE WHEN CONSTRAINT_NAME IN (
        'chk_direct_upload_size', 'chk_direct_upload_expiry', 'chk_direct_upload_lease', 'chk_direct_upload_terminal'
    ) AND ENFORCED = 'YES' THEN 1 END),
    COUNT(CASE WHEN CONSTRAINT_NAME = 'chk_direct_upload_cleanup' THEN 1 END),
    COUNT(CASE WHEN CONSTRAINT_NAME = 'chk_direct_upload_cleanup' AND ENFORCED = 'YES' THEN 1 END)
INTO @direct_baseline_checks, @direct_cleanup_check, @direct_valid_check
FROM information_schema.TABLE_CONSTRAINTS
WHERE TABLE_SCHEMA = @direct_schema AND TABLE_NAME = 'direct_upload_session' AND CONSTRAINT_TYPE = 'CHECK';

SET @direct_media_link = EXISTS (
    SELECT 1 FROM information_schema.KEY_COLUMN_USAGE
    WHERE TABLE_SCHEMA = @direct_schema AND TABLE_NAME = 'media' AND CONSTRAINT_NAME = 'fk_media_direct_upload'
        AND COLUMN_NAME = 'direct_upload_uuid' AND REFERENCED_TABLE_SCHEMA = @direct_schema
        AND REFERENCED_TABLE_NAME = 'direct_upload_session' AND REFERENCED_COLUMN_NAME = 'upload_uuid'
);
SET @direct_initial = @direct_session_columns = 12 AND @direct_added_columns = 0
    AND @direct_added_indexes = 0 AND @direct_cleanup_check = 0;
SET @direct_applied = @direct_session_columns = 18 AND @direct_added_columns = 6 AND @direct_valid_columns = 6
    AND @direct_added_indexes = 2 AND @direct_valid_indexes = 2 AND @direct_valid_check = 1;
SET @direct_error = CASE
    WHEN @direct_schema IS NULL OR CAST(@direct_schema AS BINARY) <> 'svc_media'
        THEN 'Media single-write requires svc_media'
    WHEN @@SESSION.foreign_key_checks <> 1 THEN 'Media single-write requires foreign_key_checks = 1'
    WHEN @direct_tables <> 4 OR @direct_known_session <> 1 OR @direct_baseline_checks <> 4 OR NOT @direct_media_link
        THEN 'Media single-write requires an applied V1 schema'
    WHEN NOT (@direct_initial OR @direct_applied) THEN 'Media single-write encountered an incompatible session schema'
    ELSE NULL
END;
SELECT @direct_error AS preflight_error;
SELECT UUID_TO_BIN(@direct_error) AS preflight_assertion;

SET @direct_sql = IF(@direct_error IS NULL AND @direct_initial, '
ALTER TABLE direct_upload_session
    ADD COLUMN object_key VARBINARY(1024) NULL,
    ADD CONSTRAINT uk_direct_upload_object_key UNIQUE (object_key),
    ADD COLUMN cleanup_state VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN cleanup_failures TINYINT UNSIGNED NOT NULL DEFAULT 0,
    ADD COLUMN cleanup_next_at DATETIME(6) NULL,
    ADD COLUMN cleanup_token BINARY(16) NULL,
    ADD COLUMN cleanup_due_at DATETIME(6) GENERATED ALWAYS AS (
        CASE WHEN object_key IS NOT NULL AND completed_at IS NULL
            THEN COALESCE(cleanup_next_at, IF(cleanup_state IS NULL, expires_at, NULL)) END
    ) VIRTUAL,
    ADD INDEX idx_direct_upload_cleanup (cleanup_state, cleanup_due_at, upload_uuid),
    ADD CONSTRAINT chk_direct_upload_cleanup CHECK (
        (cleanup_state IS NULL AND cleanup_failures = 0 AND cleanup_next_at IS NULL AND cleanup_token IS NULL)
        OR (cleanup_state IS NOT NULL AND object_key IS NOT NULL AND completed_at IS NULL AND lease_token IS NULL AND (
            (cleanup_state = ''CLAIMED'' AND cleanup_token IS NOT NULL AND cleanup_next_at IS NOT NULL
                AND cleanup_failures BETWEEN 0 AND 3)
            OR (cleanup_state = ''RETRY'' AND cleanup_token IS NULL AND cleanup_next_at IS NOT NULL
                AND cleanup_failures BETWEEN 1 AND 3)
            OR (cleanup_state = ''RECHECK'' AND cleanup_token IS NULL AND cleanup_next_at IS NOT NULL
                AND cleanup_failures = 0)
            OR (cleanup_state = ''FAILED'' AND cleanup_token IS NULL AND cleanup_next_at IS NULL
                AND cleanup_failures = 4)
        ))
    )
', 'DO 0');
PREPARE media_direct_statement FROM @direct_sql;
EXECUTE media_direct_statement;
DEALLOCATE PREPARE media_direct_statement;

SHOW CREATE TABLE direct_upload_session;

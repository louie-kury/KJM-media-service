-- Apply to svc_media after 04-direct-upload-single-write.sql, before updating the application.
-- Enable new single-write sessions only after every instance supports MEMBER_PROFILE sessions.
SET @usage_column_exists = EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
        AND TABLE_NAME = 'direct_upload_session'
        AND COLUMN_NAME = 'media_usage'
);
SET @usage_baseline_exists = EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
        AND TABLE_NAME = 'direct_upload_session'
        AND COLUMN_NAME = 'object_key'
        AND COLUMN_TYPE = 'varbinary(1024)'
);
SET @usage_column_valid = EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
        AND TABLE_NAME = 'direct_upload_session'
        AND COLUMN_NAME = 'media_usage'
        AND COLUMN_TYPE = 'varchar(16)'
        AND COLLATION_NAME = 'ascii_bin'
        AND IS_NULLABLE = 'NO'
        AND COLUMN_DEFAULT = 'POST_ATTACHMENT'
);
SET @usage_check_exists = EXISTS (
    SELECT 1 FROM information_schema.TABLE_CONSTRAINTS
    WHERE TABLE_SCHEMA = DATABASE()
        AND TABLE_NAME = 'direct_upload_session'
        AND CONSTRAINT_NAME = 'chk_direct_upload_usage'
        AND CONSTRAINT_TYPE = 'CHECK'
        AND ENFORCED = 'YES'
);
SET @usage_preflight = CASE
    WHEN DATABASE() IS NULL OR CAST(DATABASE() AS BINARY) <> 'svc_media' OR NOT @usage_baseline_exists
        THEN 'Media upload usage requires svc_media after SQL 04'
    WHEN (@usage_column_exists OR @usage_check_exists) AND NOT (@usage_column_valid AND @usage_check_exists)
        THEN 'Media upload usage encountered an incompatible session schema'
    ELSE NULL
END;
SELECT @usage_preflight AS preflight_error;
SELECT UUID_TO_BIN(@usage_preflight) AS preflight_assertion;

SET @usage_sql = IF(@usage_preflight IS NULL AND NOT @usage_column_exists, '
    ALTER TABLE direct_upload_session
        ADD COLUMN media_usage VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT ''POST_ATTACHMENT'',
        ADD CONSTRAINT chk_direct_upload_usage CHECK (
            media_usage = ''POST_ATTACHMENT'' OR (media_usage = ''MEMBER_PROFILE'' AND object_key IS NOT NULL)
        )
', 'DO 0');
PREPARE media_usage_statement FROM @usage_sql;
EXECUTE media_usage_statement;
DEALLOCATE PREPARE media_usage_statement;

SHOW CREATE TABLE direct_upload_session;

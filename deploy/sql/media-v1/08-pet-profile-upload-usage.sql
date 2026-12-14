-- Apply to svc_media after SQL 05, before enabling new PET_PROFILE direct uploads.
SET @old_usage_check = EXISTS (
    SELECT 1 FROM information_schema.TABLE_CONSTRAINTS
    WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'direct_upload_session'
        AND CONSTRAINT_NAME = 'chk_direct_upload_usage' AND CONSTRAINT_TYPE = 'CHECK' AND ENFORCED = 'YES'
);
SET @pet_usage_check = EXISTS (
    SELECT 1 FROM information_schema.TABLE_CONSTRAINTS
    WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'direct_upload_session'
        AND CONSTRAINT_NAME = 'chk_direct_upload_profile_usage' AND CONSTRAINT_TYPE = 'CHECK' AND ENFORCED = 'YES'
);
SET @pet_usage_preflight = CASE
    WHEN DATABASE() IS NULL OR CAST(DATABASE() AS BINARY) <> 'svc_media'
        OR (@old_usage_check + @pet_usage_check) <> 1
        THEN 'Pet photo usage requires svc_media after SQL 05'
    ELSE NULL
END;
SELECT @pet_usage_preflight AS preflight_error;
SELECT UUID_TO_BIN(@pet_usage_preflight) AS preflight_assertion;

SET @pet_usage_sql = IF(@pet_usage_preflight IS NULL AND @old_usage_check, '
    ALTER TABLE direct_upload_session
        DROP CHECK chk_direct_upload_usage,
        ADD CONSTRAINT chk_direct_upload_profile_usage CHECK (
            media_usage = ''POST_ATTACHMENT''
            OR (media_usage IN (''MEMBER_PROFILE'', ''PET_PROFILE'') AND object_key IS NOT NULL)
        )
', 'DO 0');
PREPARE pet_usage_statement FROM @pet_usage_sql;
EXECUTE pet_usage_statement;
DEALLOCATE PREPARE pet_usage_statement;

SHOW CREATE TABLE direct_upload_session;

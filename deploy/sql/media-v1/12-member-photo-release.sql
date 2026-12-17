-- Replayed profile PUTs cannot be distinguished from A -> B -> A re-use by attachment UUID alone.
SET @member_reuse_ddl = IF(
    EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'media_attachment'
            AND COLUMN_NAME = 'member_reused'
    ),
    'DO 0',
    'ALTER TABLE media_attachment ADD COLUMN member_reused BOOLEAN NOT NULL DEFAULT FALSE'
);
PREPARE member_reuse_stmt FROM @member_reuse_ddl;
EXECUTE member_reuse_stmt;
DEALLOCATE PREPARE member_reuse_stmt;

-- A repeated PUT cannot authorize a photo that a release hid from the current profile snapshot.
SET @blocked_profile_ddl = IF(
    EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'media_photo_cleanup'
            AND COLUMN_NAME = 'blocked_profile_offset'
    ),
    'DO 0',
    'ALTER TABLE media_photo_cleanup ADD COLUMN blocked_profile_offset BIGINT NULL'
);
PREPARE blocked_profile_stmt FROM @blocked_profile_ddl;
EXECUTE blocked_profile_stmt;
DEALLOCATE PREPARE blocked_profile_stmt;

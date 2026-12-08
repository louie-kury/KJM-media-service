-- Run as a batch without --force, after pausing writes and running 01-preflight.sql.
-- MySQL commits each DDL statement. The expected intermediate states can be run again.
SET @v1_schema = DATABASE();
SET @v1_innodb_tables = (
    SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = @v1_schema AND ENGINE = 'InnoDB'
      AND TABLE_NAME IN ('media', 'media_attachment', 'outbox')
);
SET @v1_unexpected_tables = (
    SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = @v1_schema
      AND TABLE_NAME NOT IN ('media', 'media_attachment', 'outbox', 'direct_upload_session')
);
SET @v1_session_exists = EXISTS (
    SELECT 1 FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = @v1_schema AND TABLE_NAME = 'direct_upload_session'
);
SET @v1_session_marker = 'KJM media V1 initial schema';
SET @v1_known_session = EXISTS (
    SELECT 1 FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = @v1_schema AND TABLE_NAME = 'direct_upload_session'
      AND ENGINE = 'InnoDB' AND TABLE_COMMENT = @v1_session_marker
);
SET @v1_error = CASE
    WHEN @v1_schema IS NULL OR CAST(@v1_schema AS BINARY) <> 'svc_media' THEN 'Media V1 requires svc_media'
    WHEN @@SESSION.foreign_key_checks <> 1 THEN 'Media V1 requires foreign_key_checks = 1'
    WHEN @@SESSION.sql_safe_updates <> 0 THEN 'Media V1 requires SQL_SAFE_UPDATES = 0'
    WHEN @v1_innodb_tables <> 3 OR @v1_unexpected_tables <> 0 THEN 'Media V1 requires the initial three InnoDB tables'
    WHEN @v1_session_exists AND NOT @v1_known_session THEN 'Media V1 encountered an unrecognized session table'
    ELSE NULL
END;

-- A non-NULL diagnostic is not a UUID and aborts the batch, as in the previous migrations.
SELECT @v1_error AS preflight_error;
SELECT UUID_TO_BIN(@v1_error) AS preflight_assertion;

WITH inspected_columns AS (
    SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, CHARACTER_SET_NAME, COLLATION_NAME,
           COLUMN_DEFAULT, EXTRA
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = @v1_schema AND TABLE_NAME IN ('media', 'media_attachment', 'direct_upload_session')
)
SELECT
    COUNT(CASE WHEN TABLE_NAME = 'media' THEN 1 END),
    COUNT(CASE WHEN TABLE_NAME = 'media' AND (
        (COLUMN_NAME = 'id' AND COLUMN_TYPE = 'bigint' AND EXTRA = 'auto_increment')
        OR (COLUMN_NAME IN ('uuid', 'uploader_uuid') AND COLUMN_TYPE = 'char(36)' AND IS_NULLABLE = 'NO')
        OR (COLUMN_NAME = 'file_name' AND COLUMN_TYPE = 'varchar(255)' AND IS_NULLABLE = 'NO'
            AND CHARACTER_SET_NAME = 'utf8mb4')
        OR (COLUMN_NAME = 'content_type' AND COLUMN_TYPE = 'varchar(100)' AND IS_NULLABLE = 'NO')
        OR (COLUMN_NAME = 'file_size' AND COLUMN_TYPE = 'bigint' AND IS_NULLABLE = 'NO')
        OR (COLUMN_NAME IN ('created_at', 'updated_at') AND COLUMN_TYPE IN ('datetime', 'datetime(6)')
            AND IS_NULLABLE = 'NO' AND COLUMN_DEFAULT IS NULL AND EXTRA = '')
        OR (COLUMN_NAME = 'deleted_at' AND COLUMN_TYPE IN ('datetime', 'datetime(6)') AND IS_NULLABLE = 'YES'
            AND COLUMN_DEFAULT IS NULL AND EXTRA = '')
    ) THEN 1 END),
    COUNT(CASE WHEN TABLE_NAME = 'media' AND (
        (COLUMN_NAME = 'object_key' AND COLUMN_TYPE = 'varchar(500)' AND CHARACTER_SET_NAME = 'utf8mb4'
            AND IS_NULLABLE = 'NO')
        OR (COLUMN_NAME IN ('created_at', 'updated_at', 'deleted_at') AND COLUMN_TYPE = 'datetime')
    ) THEN 1 END),
    COUNT(CASE WHEN TABLE_NAME = 'media' AND (
        (COLUMN_NAME = 'object_key' AND COLUMN_TYPE = 'varbinary(1024)' AND IS_NULLABLE = 'NO')
        OR (COLUMN_NAME IN ('created_at', 'updated_at', 'deleted_at') AND COLUMN_TYPE = 'datetime(6)')
    ) THEN 1 END),
    COUNT(CASE WHEN TABLE_NAME = 'media' AND IS_NULLABLE = 'YES' AND COLUMN_DEFAULT IS NULL AND EXTRA = '' AND (
        (COLUMN_NAME = 'media_usage' AND COLUMN_TYPE = 'varchar(32)')
        OR (COLUMN_NAME = 'abandoned_at' AND COLUMN_TYPE = 'datetime(6)')
        OR (COLUMN_NAME = 'direct_upload_uuid' AND COLUMN_TYPE = 'binary(16)')
        OR (COLUMN_NAME = 'idempotency_key' AND COLUMN_TYPE = 'varchar(128)' AND COLLATION_NAME = 'ascii_bin')
        OR (COLUMN_NAME = 'checksum_sha256' AND COLUMN_TYPE = 'varbinary(32)')
    ) THEN 1 END),
    COUNT(CASE WHEN TABLE_NAME = 'media_attachment' THEN 1 END),
    COUNT(CASE WHEN TABLE_NAME = 'media_attachment' AND IS_NULLABLE = 'NO' AND (
        (COLUMN_NAME = 'id' AND COLUMN_TYPE = 'bigint' AND EXTRA = 'auto_increment')
        OR (COLUMN_NAME IN ('uuid', 'target_uuid') AND COLUMN_TYPE = 'char(36)')
        OR (COLUMN_NAME = 'media_id' AND COLUMN_TYPE = 'bigint')
        OR (COLUMN_NAME = 'target_type' AND COLUMN_TYPE = 'varchar(30)')
        OR (COLUMN_NAME = 'created_at' AND COLUMN_TYPE IN ('datetime', 'datetime(6)'))
    ) THEN 1 END),
    COUNT(CASE WHEN TABLE_NAME = 'direct_upload_session' THEN 1 END),
    COUNT(CASE WHEN TABLE_NAME = 'direct_upload_session' AND COLUMN_DEFAULT IS NULL AND EXTRA = '' AND (
        (COLUMN_NAME IN ('upload_uuid', 'uploader_uuid') AND COLUMN_TYPE = 'binary(16)' AND IS_NULLABLE = 'NO')
        OR (COLUMN_NAME = 'lease_token' AND COLUMN_TYPE = 'binary(16)' AND IS_NULLABLE = 'YES')
        OR (COLUMN_NAME IN ('idempotency_key', 'content_type') AND IS_NULLABLE = 'NO'
            AND COLLATION_NAME = 'ascii_bin'
            AND COLUMN_TYPE = IF(COLUMN_NAME = 'idempotency_key', 'varchar(128)', 'varchar(100)'))
        OR (COLUMN_NAME = 'file_name' AND COLUMN_TYPE = 'varchar(255)' AND IS_NULLABLE = 'NO'
            AND CHARACTER_SET_NAME = 'utf8mb4')
        OR (COLUMN_NAME = 'size_bytes' AND COLUMN_TYPE = 'bigint unsigned' AND IS_NULLABLE = 'NO')
        OR (COLUMN_NAME IN ('created_at', 'expires_at') AND COLUMN_TYPE = 'datetime(6)' AND IS_NULLABLE = 'NO')
        OR (COLUMN_NAME IN ('lease_until', 'completed_at') AND COLUMN_TYPE = 'datetime(6)' AND IS_NULLABLE = 'YES')
        OR (COLUMN_NAME = 'rejection' AND COLUMN_TYPE = 'varchar(40)' AND COLLATION_NAME = 'ascii_bin'
            AND IS_NULLABLE = 'YES')
    ) THEN 1 END)
INTO @v1_media_columns, @v1_base_media_columns, @v1_initial_media_types, @v1_updated_media_types,
     @v1_added_media_columns, @v1_attachment_columns, @v1_valid_attachment_columns,
     @v1_session_columns, @v1_valid_session_columns
FROM inspected_columns;

WITH unique_indexes AS (
    SELECT TABLE_NAME, INDEX_NAME,
           GROUP_CONCAT(IF(SUB_PART IS NULL, COLUMN_NAME, '!') ORDER BY SEQ_IN_INDEX) AS index_columns
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = @v1_schema AND NON_UNIQUE = 0 AND INDEX_TYPE = 'BTREE' AND IS_VISIBLE = 'YES'
    GROUP BY TABLE_NAME, INDEX_NAME
)
SELECT
    COUNT(CASE WHEN TABLE_NAME = 'media' AND (
        (INDEX_NAME = 'PRIMARY' AND index_columns = 'id')
        OR (INDEX_NAME = 'uk_media_uuid' AND index_columns = 'uuid')
        OR (INDEX_NAME = 'uk_media_object' AND index_columns = 'object_key')
    ) THEN 1 END),
    COUNT(CASE WHEN TABLE_NAME = 'media' AND (
        (INDEX_NAME = 'uk_media_direct_upload' AND index_columns = 'direct_upload_uuid')
        OR (INDEX_NAME = 'uk_media_upload_request' AND index_columns = 'uploader_uuid,idempotency_key')
    ) THEN 1 END),
    COUNT(CASE WHEN TABLE_NAME = 'media_attachment' AND (
        (INDEX_NAME = 'PRIMARY' AND index_columns = 'id')
        OR (INDEX_NAME = 'uk_attachment_uuid' AND index_columns = 'uuid')
        OR (INDEX_NAME = 'uk_attachment_target' AND index_columns = 'media_id,target_type,target_uuid')
    ) THEN 1 END),
    COUNT(CASE WHEN TABLE_NAME = 'media_attachment' AND INDEX_NAME = 'uk_attachment_media'
                AND index_columns = 'media_id' THEN 1 END),
    COUNT(CASE WHEN TABLE_NAME = 'direct_upload_session' AND (
        (INDEX_NAME = 'PRIMARY' AND index_columns = 'upload_uuid')
        OR (INDEX_NAME = 'uk_direct_upload_request' AND index_columns = 'uploader_uuid,idempotency_key')
    ) THEN 1 END)
INTO @v1_base_media_indexes, @v1_new_media_indexes, @v1_base_attachment_indexes,
     @v1_new_attachment_index, @v1_session_indexes
FROM unique_indexes;

SELECT COUNT(*), COUNT(CASE WHEN
    (COLUMN_NAME = 'id' AND COLUMN_TYPE = 'bigint' AND EXTRA = 'auto_increment')
    OR (COLUMN_NAME IN ('event_id', 'aggregate_uuid') AND COLUMN_TYPE = 'char(36)' AND IS_NULLABLE = 'NO')
    OR (COLUMN_NAME = 'event_type' AND COLUMN_TYPE = 'varchar(100)' AND IS_NULLABLE = 'NO')
    OR (COLUMN_NAME = 'payload' AND COLUMN_TYPE = 'json' AND IS_NULLABLE = 'NO')
    OR (COLUMN_NAME = 'occurred_at' AND COLUMN_TYPE = 'datetime(6)' AND IS_NULLABLE = 'NO')
    OR (COLUMN_NAME = 'published_at' AND COLUMN_TYPE = 'datetime(6)' AND IS_NULLABLE = 'YES')
    THEN 1 END)
INTO @v1_outbox_columns, @v1_valid_outbox_columns
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = @v1_schema AND TABLE_NAME = 'outbox';

SET @v1_reserved_media_indexes = (
    SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = @v1_schema AND TABLE_NAME = 'media'
      AND INDEX_NAME IN ('uk_media_direct_upload', 'uk_media_upload_request')
);
SET @v1_reserved_attachment_index = EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = @v1_schema AND TABLE_NAME = 'media_attachment' AND INDEX_NAME = 'uk_attachment_media'
);
SELECT
    COUNT(CASE WHEN TABLE_NAME = 'media_attachment' AND CONSTRAINT_NAME = 'fk_attachment_media' THEN 1 END),
    COUNT(CASE WHEN TABLE_NAME = 'media_attachment' AND CONSTRAINT_NAME = 'fk_attachment_media'
                AND COLUMN_NAME = 'media_id' AND REFERENCED_TABLE_SCHEMA = @v1_schema
                AND REFERENCED_TABLE_NAME = 'media' AND REFERENCED_COLUMN_NAME = 'id' THEN 1 END),
    COUNT(CASE WHEN CONSTRAINT_NAME = 'fk_media_direct_upload' THEN 1 END),
    COUNT(CASE WHEN TABLE_NAME = 'media' AND CONSTRAINT_NAME = 'fk_media_direct_upload'
                AND COLUMN_NAME = 'direct_upload_uuid' AND REFERENCED_TABLE_SCHEMA = @v1_schema
                AND REFERENCED_TABLE_NAME = 'direct_upload_session' AND REFERENCED_COLUMN_NAME = 'upload_uuid'
                THEN 1 END),
    COUNT(CASE WHEN TABLE_NAME = 'media' THEN 1 END)
INTO @v1_attachment_fk_columns, @v1_valid_attachment_fk, @v1_reserved_media_fk,
     @v1_valid_media_fk, @v1_media_fk_columns
FROM information_schema.KEY_COLUMN_USAGE
WHERE TABLE_SCHEMA = @v1_schema AND REFERENCED_TABLE_NAME IS NOT NULL;

SET @v1_attachment_check = EXISTS (
    SELECT 1 FROM information_schema.TABLE_CONSTRAINTS
    WHERE TABLE_SCHEMA = @v1_schema AND TABLE_NAME = 'media_attachment'
      AND CONSTRAINT_NAME = 'chk_attachment_target' AND CONSTRAINT_TYPE = 'CHECK' AND ENFORCED = 'YES'
);
SET @v1_session_checks = (
    SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
    WHERE TABLE_SCHEMA = @v1_schema AND TABLE_NAME = 'direct_upload_session'
      AND CONSTRAINT_TYPE = 'CHECK' AND ENFORCED = 'YES'
      AND CONSTRAINT_NAME IN (
          'chk_direct_upload_size', 'chk_direct_upload_expiry',
          'chk_direct_upload_lease', 'chk_direct_upload_terminal'
      )
);
SET @v1_session_check_names = (
    SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
    WHERE CONSTRAINT_SCHEMA = @v1_schema AND CONSTRAINT_TYPE = 'CHECK'
      AND CONSTRAINT_NAME IN (
          'chk_direct_upload_size', 'chk_direct_upload_expiry',
          'chk_direct_upload_lease', 'chk_direct_upload_terminal'
      )
);

SET @v1_media_initial = @v1_media_columns = 10 AND @v1_initial_media_types = 4
    AND @v1_reserved_media_indexes = 0 AND @v1_reserved_media_fk = 0 AND @v1_media_fk_columns = 0;
SET @v1_media_updated = @v1_media_columns = 15 AND @v1_updated_media_types = 4
    AND @v1_added_media_columns = 5 AND @v1_new_media_indexes = 2
    AND @v1_reserved_media_fk = 1 AND @v1_valid_media_fk = 1 AND @v1_media_fk_columns = 1;
SET @v1_error = CASE
    WHEN @v1_error IS NOT NULL THEN @v1_error
    WHEN @v1_base_media_columns <> 9 OR @v1_base_media_indexes <> 3
        OR NOT (@v1_media_initial OR @v1_media_updated) THEN 'Media V1 encountered an incompatible media structure'
    WHEN @v1_attachment_columns <> 6 OR @v1_valid_attachment_columns <> 6
        OR @v1_base_attachment_indexes <> 3 OR NOT @v1_attachment_check
        OR @v1_attachment_fk_columns <> 1 OR @v1_valid_attachment_fk <> 1
        OR @v1_reserved_attachment_index <> @v1_new_attachment_index
        THEN 'Media V1 encountered an incompatible media_attachment structure'
    WHEN @v1_outbox_columns <> 7 OR @v1_valid_outbox_columns <> 7
        THEN 'Media V1 encountered an incompatible outbox structure'
    WHEN NOT @v1_session_exists AND (@v1_media_updated OR @v1_session_check_names <> 0)
        THEN 'Media V1 encountered unexpected direct session constraints'
    WHEN @v1_session_exists AND (@v1_session_columns <> 12 OR @v1_valid_session_columns <> 12
        OR @v1_session_indexes <> 2 OR @v1_session_checks <> 4 OR @v1_session_check_names <> 4)
        THEN 'Media V1 encountered an incompatible direct session structure'
    WHEN @v1_new_attachment_index = 1 AND NOT @v1_media_updated
        THEN 'Media V1 encountered an unexpected partial migration'
    ELSE NULL
END;
SELECT @v1_error AS preflight_error;
SELECT UUID_TO_BIN(@v1_error) AS preflight_assertion;

SET @v1_duplicate_attachments = NULL, @v1_unsafe_keys = NULL, @v1_orphan_attachments = NULL,
    @v1_noncanonical_targets = NULL;
SET @v1_sql = IF(@v1_error IS NULL, '
    SELECT EXISTS (SELECT 1 FROM media_attachment GROUP BY media_id HAVING COUNT(*) > 1),
           EXISTS (SELECT 1 FROM media WHERE OCTET_LENGTH(object_key) > 1024
                   OR CAST(object_key AS BINARY) <> CAST(CONVERT(object_key USING utf8mb4) AS BINARY)),
           EXISTS (SELECT 1 FROM media_attachment a LEFT JOIN media m ON m.id = a.media_id WHERE m.id IS NULL),
           EXISTS (SELECT 1 FROM media_attachment WHERE CAST(target_type AS BINARY) NOT IN
                   (''PROFILE'', ''POST'', ''PET'', ''CONSULTATION''))
    INTO @v1_duplicate_attachments, @v1_unsafe_keys, @v1_orphan_attachments, @v1_noncanonical_targets', 'DO 0');
PREPARE media_v1_statement FROM @v1_sql;
EXECUTE media_v1_statement;
DEALLOCATE PREPARE media_v1_statement;

SET @v1_error = CASE
    WHEN @v1_error IS NOT NULL THEN @v1_error
    WHEN @v1_duplicate_attachments IS NULL OR @v1_unsafe_keys IS NULL OR @v1_orphan_attachments IS NULL
        OR @v1_noncanonical_targets IS NULL
        THEN 'Media V1 data preflight did not complete'
    WHEN @v1_duplicate_attachments THEN 'Media V1 requires at most one existing attachment per media'
    WHEN @v1_unsafe_keys THEN 'Media V1 found object keys over 1024 bytes or incompatible UTF-8'
    WHEN @v1_orphan_attachments THEN 'Media V1 found attachments without media'
    WHEN @v1_noncanonical_targets THEN 'Media V1 found noncanonical attachment target types'
    ELSE NULL
END;
SELECT @v1_error AS preflight_error;
SELECT UUID_TO_BIN(@v1_error) AS preflight_assertion;

SET @v1_sql = IF(@v1_error IS NULL AND NOT @v1_session_exists, CONCAT('
    CREATE TABLE direct_upload_session (
        upload_uuid BINARY(16) NOT NULL,
        uploader_uuid BINARY(16) NOT NULL,
        idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
        file_name VARCHAR(255) CHARACTER SET utf8mb4 NOT NULL,
        content_type VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
        size_bytes BIGINT UNSIGNED NOT NULL,
        created_at DATETIME(6) NOT NULL,
        expires_at DATETIME(6) NOT NULL,
        lease_token BINARY(16) NULL,
        lease_until DATETIME(6) NULL,
        completed_at DATETIME(6) NULL,
        rejection VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NULL,
        PRIMARY KEY (upload_uuid),
        CONSTRAINT uk_direct_upload_request UNIQUE (uploader_uuid, idempotency_key),
        CONSTRAINT chk_direct_upload_size CHECK (size_bytes BETWEEN 1 AND 10000000),
        CONSTRAINT chk_direct_upload_expiry CHECK (expires_at > created_at),
        CONSTRAINT chk_direct_upload_lease CHECK ((lease_token IS NULL) = (lease_until IS NULL)),
        CONSTRAINT chk_direct_upload_terminal CHECK (
            (completed_at IS NULL OR rejection IS NULL)
            AND ((completed_at IS NULL AND rejection IS NULL) OR lease_token IS NULL)
        )
    ) ENGINE=InnoDB COMMENT=', QUOTE(@v1_session_marker)), 'DO 0');
PREPARE media_v1_statement FROM @v1_sql;
EXECUTE media_v1_statement;
DEALLOCATE PREPARE media_v1_statement;

SET @v1_sql = IF(@v1_error IS NULL AND @v1_media_initial, '
    ALTER TABLE media
        MODIFY COLUMN object_key VARBINARY(1024) NOT NULL,
        MODIFY COLUMN created_at DATETIME(6) NOT NULL,
        MODIFY COLUMN updated_at DATETIME(6) NOT NULL,
        MODIFY COLUMN deleted_at DATETIME(6) NULL,
        ADD COLUMN media_usage VARCHAR(32) NULL,
        ADD COLUMN abandoned_at DATETIME(6) NULL,
        ADD COLUMN direct_upload_uuid BINARY(16) NULL,
        ADD COLUMN idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
        ADD COLUMN checksum_sha256 VARBINARY(32) NULL,
        ADD CONSTRAINT uk_media_direct_upload UNIQUE (direct_upload_uuid),
        ADD CONSTRAINT uk_media_upload_request UNIQUE (uploader_uuid, idempotency_key),
        ADD CONSTRAINT fk_media_direct_upload FOREIGN KEY (direct_upload_uuid) REFERENCES direct_upload_session (upload_uuid)',
    'DO 0');
PREPARE media_v1_statement FROM @v1_sql;
EXECUTE media_v1_statement;
DEALLOCATE PREPARE media_v1_statement;

SET @v1_sql = IF(@v1_error IS NULL AND @v1_new_attachment_index = 0, '
    ALTER TABLE media_attachment ADD CONSTRAINT uk_attachment_media UNIQUE (media_id)', 'DO 0');
PREPARE media_v1_statement FROM @v1_sql;
EXECUTE media_v1_statement;
DEALLOCATE PREPARE media_v1_statement;

-- The original attachment identifies the usage only for an unambiguous POST.
SET @v1_sql = IF(@v1_error IS NULL, '
    UPDATE media m JOIN media_attachment a ON a.media_id = m.id
    SET m.media_usage = ''POST_ATTACHMENT''
    WHERE m.media_usage IS NULL AND CAST(a.target_type AS BINARY) = ''POST''', 'DO 0');
START TRANSACTION;
PREPARE media_v1_statement FROM @v1_sql;
EXECUTE media_v1_statement;
DEALLOCATE PREPARE media_v1_statement;
COMMIT;

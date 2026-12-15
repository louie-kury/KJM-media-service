-- Apply after 07-post-attachment-order.sql and before deploying photo retention.
SET @post_photo_retention_ddl = IF(
    EXISTS (
        SELECT 1
        FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
            AND TABLE_NAME = 'post_attachment_lock'
            AND COLUMN_NAME = 'retained'
    ),
    'DO 0',
    'ALTER TABLE post_attachment_lock ADD COLUMN retained BOOLEAN NOT NULL DEFAULT FALSE'
);
PREPARE post_photo_retention_stmt FROM @post_photo_retention_ddl;
EXECUTE post_photo_retention_stmt;
DEALLOCATE PREPARE post_photo_retention_stmt;

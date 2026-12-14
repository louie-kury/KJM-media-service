-- Apply before deploying the ordered post attachment API.
-- Existing writers may still add rows without an order during rollout.
SET @post_attachment_order_ddl = IF(
    EXISTS (
        SELECT 1
        FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
            AND TABLE_NAME = 'media_attachment'
            AND COLUMN_NAME = 'sort_order'
    ),
    'DO 0',
    'ALTER TABLE media_attachment ADD COLUMN sort_order BIGINT NULL'
);
PREPARE post_attachment_order_stmt FROM @post_attachment_order_ddl;
EXECUTE post_attachment_order_stmt;
DEALLOCATE PREPARE post_attachment_order_stmt;

UPDATE media_attachment SET sort_order = id WHERE target_type = 'POST' AND sort_order IS NULL;

-- An upsert locks the same row for each post, including posts without attachments.
CREATE TABLE IF NOT EXISTS post_attachment_lock (
    post_uuid CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY
) ENGINE=InnoDB;

-- Apply after 10-photo-cleanup.sql. Keep successful and rejected keys for replay.
CREATE TABLE IF NOT EXISTS post_attachment_operation (
    operation_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    outcome VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL
) ENGINE=InnoDB;

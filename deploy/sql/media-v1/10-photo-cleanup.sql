-- Apply before deploying the application. Existing abandoned rows are deliberately untouched.
CREATE TABLE IF NOT EXISTS media_photo_cleanup (
    media_id BIGINT NOT NULL PRIMARY KEY,
    source VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    released_attachment_uuid CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    released_at DATETIME(6) NOT NULL,
    claim_until DATETIME(6) NULL,
    claim_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    INDEX idx_photo_cleanup_due (source, released_at, media_id),
    CONSTRAINT fk_photo_cleanup_media FOREIGN KEY (media_id) REFERENCES media(id)
) ENGINE=InnoDB;

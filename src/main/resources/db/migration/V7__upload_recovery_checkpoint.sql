CREATE TABLE IF NOT EXISTS upload_recovery_checkpoint (
    id INT NOT NULL,
    version BIGINT NOT NULL,
    cutoff_at DATETIME(6) NULL,
    cursor_updated_at DATETIME(6) NULL,
    cursor_job_uuid BINARY(16) NULL,
    PRIMARY KEY (id),
    CONSTRAINT chk_upload_recovery_checkpoint_id CHECK (id = 1),
    CONSTRAINT chk_upload_recovery_checkpoint_version CHECK (version >= 0),
    CONSTRAINT chk_upload_recovery_checkpoint_cursor CHECK (
        (cursor_updated_at IS NULL AND cursor_job_uuid IS NULL)
        OR (
            cursor_updated_at IS NOT NULL AND cursor_job_uuid IS NOT NULL
            AND cutoff_at IS NOT NULL AND cursor_updated_at <= cutoff_at
        )
    )
) ENGINE=InnoDB;

INSERT INTO upload_recovery_checkpoint (id, version) VALUES (1, 0)
ON DUPLICATE KEY UPDATE id = upload_recovery_checkpoint.id;

ALTER TABLE upload_job
    ADD COLUMN idempotency_key VARBINARY(128) NULL,
    ADD COLUMN storage_rejected BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT uk_upload_job_request UNIQUE (uploader_uuid, idempotency_key),
    ADD CONSTRAINT chk_upload_job_request CHECK (
        idempotency_key IS NULL OR (
            OCTET_LENGTH(idempotency_key) > 0
            AND NOT REGEXP_LIKE(CONVERT(idempotency_key USING latin1), '[^A-Za-z0-9._-]', 'c')
            AND checksum_sha256 IS NOT NULL
        )
    ),
    ADD CONSTRAINT chk_upload_job_rejection CHECK (
        storage_rejected = FALSE
        OR (storage_rejected = TRUE AND idempotency_key IS NOT NULL AND CAST(status AS BINARY) = 'PREPARED')
    );

CREATE TABLE media (
    id BIGINT NOT NULL AUTO_INCREMENT,
    uuid CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    uploader_uuid CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    upload_job_uuid BINARY(16) NOT NULL,
    object_key VARBINARY(1024) NOT NULL,
    media_usage VARCHAR(32) NOT NULL,
    file_name VARCHAR(255) CHARACTER SET utf8mb4 NOT NULL,
    content_type VARCHAR(100) NOT NULL,
    file_size BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    deleted_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_media_uuid (uuid),
    UNIQUE KEY uk_media_upload_job (upload_job_uuid),
    UNIQUE KEY uk_media_object (object_key),
    KEY idx_media_uploader_created (uploader_uuid, created_at),
    CONSTRAINT fk_media_upload_job FOREIGN KEY (upload_job_uuid) REFERENCES upload_job (job_uuid),
    CONSTRAINT chk_media_file_size CHECK (file_size > 0)
) ENGINE=InnoDB;

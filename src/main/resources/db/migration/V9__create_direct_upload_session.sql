-- Apply with a client that stops at the first SQL error.
CREATE TABLE IF NOT EXISTS direct_upload_session (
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
);

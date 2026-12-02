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

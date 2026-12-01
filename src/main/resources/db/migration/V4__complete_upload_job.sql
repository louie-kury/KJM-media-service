ALTER TABLE upload_job
    ADD COLUMN checksum_sha256 VARBINARY(32) NULL,
    DROP CHECK chk_upload_job_status,
    ADD CONSTRAINT chk_upload_job_status CHECK (CAST(status AS BINARY) IN ('PREPARED', 'COMPLETED')),
    ADD CONSTRAINT chk_upload_job_checksum CHECK (
        checksum_sha256 IS NULL OR (OCTET_LENGTH(checksum_sha256) = 32 AND file_name IS NOT NULL)
    ),
    ADD CONSTRAINT chk_upload_job_completion CHECK (status <> 'COMPLETED' OR checksum_sha256 IS NOT NULL);

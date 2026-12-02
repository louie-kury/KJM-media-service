ALTER TABLE upload_job
    ADD COLUMN file_name VARCHAR(255) CHARACTER SET utf8mb4 NULL,
    ADD COLUMN content_type VARCHAR(100) NULL,
    ADD COLUMN file_size BIGINT NULL,
    ADD CONSTRAINT chk_upload_job_metadata CHECK (
        (file_name IS NULL AND content_type IS NULL AND file_size IS NULL)
        OR (file_name IS NOT NULL AND content_type IS NOT NULL AND file_size IS NOT NULL AND file_size > 0)
    );

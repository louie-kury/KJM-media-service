CREATE TABLE upload_job (
    job_uuid BINARY(16) NOT NULL,
    object_key VARBINARY(1024) NOT NULL,
    uploader_uuid BINARY(16) NOT NULL,
    media_usage VARCHAR(32) NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (job_uuid),
    UNIQUE KEY uk_upload_job_object_key (object_key),
    CONSTRAINT chk_upload_job_status CHECK (status = 'PREPARED')
) ENGINE=InnoDB;

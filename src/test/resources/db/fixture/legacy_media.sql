CREATE TABLE media (
    id BIGINT NOT NULL AUTO_INCREMENT,
    uuid CHAR(36) NOT NULL,
    uploader_uuid CHAR(36) NOT NULL,
    file_name VARCHAR(255) CHARACTER SET utf8mb3 NOT NULL,
    content_type VARCHAR(100) NOT NULL,
    object_key VARCHAR(500) NOT NULL,
    file_size BIGINT NOT NULL,
    deleted_at DATETIME NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_media_uuid (uuid),
    UNIQUE KEY uk_media_object (object_key),
    KEY idx_media_uploader_created (uploader_uuid, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE media_attachment (
    id BIGINT NOT NULL AUTO_INCREMENT,
    uuid CHAR(36) NOT NULL,
    media_id BIGINT NOT NULL,
    target_type VARCHAR(30) NOT NULL,
    target_uuid CHAR(36) NOT NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_attachment_uuid (uuid),
    UNIQUE KEY uk_attachment_target (media_id, target_type, target_uuid),
    KEY idx_attachment_target (target_type, target_uuid),
    CONSTRAINT fk_attachment_media FOREIGN KEY (media_id) REFERENCES media (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO media VALUES (
    41, '00000000-0000-0000-0000-000000000041', '00000000-0000-0000-0000-000000000042',
    '이전.png', 'image/png', '이전/파일.png', 11, NULL, '2026-01-01', '2026-01-01'
);
INSERT INTO media_attachment VALUES (
    51, '00000000-0000-0000-0000-000000000051', 41, 'POST',
    '00000000-0000-0000-0000-000000000052', '2026-01-01'
);

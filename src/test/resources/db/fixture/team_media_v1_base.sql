CREATE TABLE media (
  id           BIGINT       NOT NULL AUTO_INCREMENT,
  uuid         CHAR(36)     NOT NULL,
  uploader_uuid CHAR(36)    NOT NULL,
  file_name    VARCHAR(255) NOT NULL,
  content_type VARCHAR(100) NOT NULL,
  object_key   VARCHAR(500) NOT NULL,
  file_size    BIGINT       NOT NULL,
  deleted_at   DATETIME     NULL,
  created_at   DATETIME     NOT NULL,
  updated_at   DATETIME     NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_media_uuid (uuid),
  UNIQUE KEY uk_media_object (object_key),
  KEY idx_media_uploader_created (uploader_uuid, created_at)
) ENGINE=InnoDB COMMENT='파일 원본';

CREATE TABLE media_attachment (
  id          BIGINT      NOT NULL AUTO_INCREMENT,
  uuid        CHAR(36)    NOT NULL,
  media_id    BIGINT      NOT NULL,
  target_type VARCHAR(30) NOT NULL,
  target_uuid CHAR(36)    NOT NULL,
  created_at  DATETIME    NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_attachment_uuid (uuid),
  UNIQUE KEY uk_attachment_target (media_id, target_type, target_uuid),
  KEY idx_attachment_target (target_type, target_uuid),
  CONSTRAINT fk_attachment_media FOREIGN KEY (media_id) REFERENCES media (id),
  CONSTRAINT chk_attachment_target CHECK (target_type IN ('PROFILE', 'POST', 'PET', 'CONSULTATION'))
) ENGINE=InnoDB COMMENT='첨부 중계. 대상 서비스 행을 FK 로 잡지 않는다';

CREATE TABLE outbox (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  event_id       CHAR(36)     NOT NULL,
  event_type     VARCHAR(100) NOT NULL,
  aggregate_uuid CHAR(36)     NOT NULL,
  payload        JSON         NOT NULL,
  occurred_at    DATETIME(6)  NOT NULL,
  published_at   DATETIME(6)  NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_outbox_event (event_id),
  KEY idx_outbox_unpublished (published_at, id)
) ENGINE=InnoDB COMMENT='media 트랜잭셔널 아웃박스';

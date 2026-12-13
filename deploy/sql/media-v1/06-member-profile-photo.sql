-- Apply before enabling the member profile Kafka consumer.
CREATE TABLE IF NOT EXISTS member_profile_photo (
    account_uuid CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    media_uuid CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    withdrawn BOOLEAN NOT NULL DEFAULT FALSE,
    last_event_uuid CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    kafka_partition INT NOT NULL,
    kafka_offset BIGINT NOT NULL,
    -- The zero UUID identifies current state. Other rows are durable Kafka event receipts.
    PRIMARY KEY (account_uuid, last_event_uuid)
) ENGINE=InnoDB;

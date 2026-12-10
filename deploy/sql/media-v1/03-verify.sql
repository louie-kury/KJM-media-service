-- Read-only. Run before resuming application writes. Run SHOW GRANTS while signed in as each account.
SELECT DATABASE() AS schema_name, VERSION() AS mysql_version, CURRENT_USER() AS account;
SELECT UUID_TO_BIN(IF(CAST(DATABASE() AS BINARY) = 'svc_media', NULL, 'Media V1 requires svc_media'))
    AS schema_assertion;
SHOW GRANTS;

SELECT TABLE_NAME, TABLE_TYPE, ENGINE
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
ORDER BY TABLE_NAME;

SHOW CREATE TABLE direct_upload_session;
SHOW CREATE TABLE media;
SHOW CREATE TABLE media_attachment;

-- The session must have four enforced CHECK expressions.
SELECT tc.CONSTRAINT_NAME, tc.ENFORCED, cc.CHECK_CLAUSE
FROM information_schema.TABLE_CONSTRAINTS tc
JOIN information_schema.CHECK_CONSTRAINTS cc
    ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA AND cc.CONSTRAINT_NAME = tc.CONSTRAINT_NAME
WHERE tc.TABLE_SCHEMA = DATABASE() AND tc.TABLE_NAME = 'direct_upload_session' AND tc.CONSTRAINT_TYPE = 'CHECK'
ORDER BY tc.CONSTRAINT_NAME;

-- Counts other than legacy_media_without_usage must be zero. Unknown legacy usage remains NULL.
SELECT
    (SELECT COUNT(*)
     FROM direct_upload_session s LEFT JOIN media m ON m.direct_upload_uuid = s.upload_uuid
     WHERE (s.completed_at IS NULL) <> (m.id IS NULL)
         OR (m.id IS NOT NULL AND CAST(LOWER(m.uploader_uuid) AS BINARY) <> CAST(BIN_TO_UUID(s.uploader_uuid) AS BINARY)))
        AS inconsistent_session_links,
    (SELECT COUNT(*) FROM media_attachment a LEFT JOIN media m ON m.id = a.media_id WHERE m.id IS NULL)
        AS attachments_without_media,
    (SELECT COUNT(*) FROM media_attachment WHERE CAST(target_type AS BINARY) NOT IN
        ('PROFILE', 'POST', 'PET', 'CONSULTATION')) AS noncanonical_attachment_targets,
    (SELECT COUNT(*) FROM media_attachment a JOIN media m ON m.id = a.media_id
     WHERE CAST(a.target_type AS BINARY) = 'POST' AND NOT (CAST(m.media_usage AS BINARY) <=> 'POST_ATTACHMENT'))
        AS unclassified_post_attachments,
    (SELECT COUNT(*) FROM media WHERE media_usage IS NULL) AS legacy_media_without_usage;

-- Compare counts and checksums from the same write pause. Only pre-existing fields are included.
SELECT 'media' AS table_name, COUNT(*) AS row_count, BIT_XOR(CRC32(JSON_ARRAY(
    id, uuid, uploader_uuid, file_name, content_type, HEX(CAST(object_key AS BINARY)), file_size,
    DATE_FORMAT(deleted_at, '%Y-%m-%d %H:%i:%s.%f'),
    DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f'),
    DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s.%f')
))) AS row_checksum
FROM media
UNION ALL
SELECT 'media_attachment', COUNT(*), BIT_XOR(CRC32(JSON_ARRAY(
    id, uuid, media_id, target_type, target_uuid, DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f')
)))
FROM media_attachment
UNION ALL
SELECT 'outbox', COUNT(*), BIT_XOR(CRC32(JSON_ARRAY(
    id, event_id, event_type, aggregate_uuid, payload,
    DATE_FORMAT(occurred_at, '%Y-%m-%d %H:%i:%s.%f'),
    DATE_FORMAT(published_at, '%Y-%m-%d %H:%i:%s.%f')
)))
FROM outbox;

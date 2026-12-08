-- Read-only. Select the approved development svc_media database in the client.
SELECT DATABASE() AS schema_name, VERSION() AS mysql_version, CURRENT_USER() AS account,
       @@SESSION.foreign_key_checks AS foreign_key_checks, @@SESSION.sql_safe_updates AS sql_safe_updates;
SELECT UUID_TO_BIN(IF(CAST(DATABASE() AS BINARY) = 'svc_media', NULL, 'Media V1 requires svc_media'))
    AS schema_assertion;
SHOW GRANTS;

SELECT TABLE_NAME, TABLE_TYPE, ENGINE, TABLE_COMMENT
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
ORDER BY TABLE_NAME;

SHOW CREATE TABLE media;
SHOW CREATE TABLE media_attachment;
SHOW CREATE TABLE outbox;

SELECT
    (SELECT COUNT(*) FROM (
        SELECT media_id FROM media_attachment GROUP BY media_id HAVING COUNT(*) > 1
    ) AS duplicate_attachments) AS media_with_multiple_attachments,
    (SELECT COUNT(*) FROM media_attachment a LEFT JOIN media m ON m.id = a.media_id WHERE m.id IS NULL)
        AS attachments_without_media,
    (SELECT COUNT(*) FROM media WHERE OCTET_LENGTH(object_key) > 1024
        OR CAST(object_key AS BINARY) <> CAST(CONVERT(object_key USING utf8mb4) AS BINARY))
        AS unsafe_object_keys,
    (SELECT COUNT(*) FROM media_attachment WHERE CAST(target_type AS BINARY) NOT IN
        ('PROFILE', 'POST', 'PET', 'CONSULTATION')) AS noncanonical_attachment_targets,
    (SELECT COUNT(*) FROM media_attachment WHERE CAST(target_type AS BINARY) = 'POST')
        AS legacy_post_attachments;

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

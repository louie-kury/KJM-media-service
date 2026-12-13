package com.louiekury.media.upload.adapter.out.mysql.repository;

import com.louiekury.media.upload.adapter.out.mysql.entity.PublishedMediaJpaEntity;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PublishedMediaJpaRepository extends JpaRepository<PublishedMediaJpaEntity, Long> {
    @Query(value = """
            SELECT m.id, m.uuid AS publicId, m.uploader_uuid AS uploaderId,
                CONVERT(m.object_key USING utf8mb4) AS objectKey, m.media_usage AS mediaUsage,
                m.file_name AS fileName, m.content_type AS contentType, m.file_size AS fileSize,
                m.created_at AS createdAt, m.abandoned_at AS abandonedAt, a.target_type AS targetType,
                a.target_uuid AS targetId
            FROM media m
            LEFT JOIN media_attachment a ON a.media_id = m.id
            WHERE m.uuid = :uuid AND m.deleted_at IS NULL AND CAST(m.media_usage AS BINARY) IN
                ('MEMBER_PROFILE', 'PET_PROFILE', 'POST_ATTACHMENT', 'HEALTH_ATTACHMENT', 'CONSULTATION_ATTACHMENT')
            """, nativeQuery = true)
    Optional<PublishedMediaAccessRow> findAccessRow(@Param("uuid") String uuid);

    @Query(value = """
            SELECT a.target_uuid AS targetUuid, m.uuid AS mediaId, a.id AS sortOrder
            FROM media_attachment a
            JOIN media m ON m.id = a.media_id
            WHERE a.target_type = 'POST' AND a.target_uuid IN (:postIds)
                AND m.deleted_at IS NULL AND m.abandoned_at IS NULL
                AND CAST(m.media_usage AS BINARY) = 'POST_ATTACHMENT'
            ORDER BY a.id
            """, nativeQuery = true)
    List<PostAttachmentRow> findPostAttachments(@Param("postIds") Collection<String> postIds);

    @Query(value = "SELECT id FROM media WHERE uuid = :uuid FOR UPDATE", nativeQuery = true)
    Optional<Long> lockMediaId(@Param("uuid") String uuid);

    @Modifying
    @Query(value = "UPDATE media SET abandoned_at = :now, updated_at = :now WHERE id = :id", nativeQuery = true)
    void markAbandoned(@Param("id") long id, @Param("now") LocalDateTime now);

    @Modifying
    @Query(value = """
            INSERT INTO media_attachment (uuid, media_id, target_type, target_uuid, created_at)
            VALUES (:attachmentId, :mediaId, :targetType, :targetId, :now)
            """, nativeQuery = true)
    void insertAttachment(
        @Param("mediaId") long mediaId,
        @Param("attachmentId") String attachmentId,
        @Param("targetType") String targetType,
        @Param("targetId") String targetId,
        @Param("now") LocalDateTime now
    );
}

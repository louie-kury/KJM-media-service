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
                a.target_uuid AS targetId, a.uuid AS attachmentId
            FROM media m
            LEFT JOIN media_attachment a ON a.media_id = m.id
            WHERE m.uuid = :uuid AND m.deleted_at IS NULL AND CAST(m.media_usage AS BINARY) IN
                ('MEMBER_PROFILE', 'PET_PROFILE', 'POST_ATTACHMENT', 'HEALTH_ATTACHMENT', 'CONSULTATION_ATTACHMENT')
            """, nativeQuery = true)
    Optional<PublishedMediaAccessRow> findAccessRow(@Param("uuid") String uuid);

    @Query(value = """
            SELECT a.target_uuid AS targetUuid, m.uuid AS mediaId, COALESCE(a.sort_order, a.id) AS sortOrder
            FROM media_attachment a
            JOIN media m ON m.id = a.media_id
            WHERE a.target_type = 'POST' AND a.target_uuid IN (:postIds)
                AND m.deleted_at IS NULL AND m.abandoned_at IS NULL
                AND CAST(m.media_usage AS BINARY) = 'POST_ATTACHMENT'
            ORDER BY COALESCE(a.sort_order, a.id), a.id
            """, nativeQuery = true)
    List<PostAttachmentRow> findPostAttachments(@Param("postIds") Collection<String> postIds);

    @Query(value = """
            SELECT m.uuid
            FROM media_attachment a
            JOIN media m ON m.id = a.media_id
            WHERE a.target_type = 'POST' AND a.target_uuid = :postId
            ORDER BY COALESCE(a.sort_order, a.id), a.id
            """, nativeQuery = true)
    List<String> findCurrentPostAttachmentIds(@Param("postId") String postId);

    @Query(value = """
            SELECT m.id, m.uploader_uuid AS uploaderId, m.media_usage AS mediaUsage,
                m.abandoned_at AS abandonedAt, m.deleted_at AS deletedAt, a.target_type AS targetType,
                a.target_uuid AS targetId, a.sort_order AS sortOrder
            FROM media m
            LEFT JOIN media_attachment a ON a.media_id = m.id
            WHERE m.id = :id
            FOR UPDATE
            """, nativeQuery = true)
    Optional<LockedPostAttachmentMediaRow> findLockedPostAttachmentMedia(@Param("id") long id);

    @Query(value = """
            SELECT COALESCE(MAX(COALESCE(a.sort_order, a.id)), 0) + 1
            FROM media_attachment a
            WHERE a.target_type = 'POST' AND a.target_uuid = :postId
            """, nativeQuery = true)
    long nextPostAttachmentOrder(@Param("postId") String postId);

    @Modifying
    @Query(value = """
            DELETE FROM media_attachment
            WHERE media_id = :mediaId AND target_type = 'POST' AND target_uuid = :postId
            """, nativeQuery = true)
    void deletePostAttachment(@Param("postId") String postId, @Param("mediaId") long mediaId);

    @Modifying
    @Query(value = """
            UPDATE media_attachment SET sort_order = :sortOrder
            WHERE media_id = :mediaId AND target_type = 'POST' AND target_uuid = :postId
            """, nativeQuery = true)
    void reorderPostAttachment(
        @Param("postId") String postId,
        @Param("mediaId") long mediaId,
        @Param("sortOrder") long sortOrder
    );

    @Query(value = "SELECT id FROM media WHERE uuid = :uuid FOR UPDATE", nativeQuery = true)
    Optional<Long> lockMediaId(@Param("uuid") String uuid);

    @Modifying
    @Query(value = "UPDATE media SET abandoned_at = :now, updated_at = :now WHERE id = :id", nativeQuery = true)
    void markAbandoned(@Param("id") long id, @Param("now") LocalDateTime now);

    @Modifying
    @Query(value = """
            UPDATE media_attachment a
            LEFT JOIN media_photo_cleanup c ON c.media_id = a.media_id AND c.source = 'MEMBER_RELEASE'
            LEFT JOIN member_profile_photo p ON p.account_uuid = a.target_uuid
                AND p.last_event_uuid = '00000000-0000-0000-0000-000000000000'
            SET a.member_reused = TRUE, c.blocked_profile_offset = COALESCE(p.kafka_offset, -1)
            WHERE a.media_id = :mediaId AND a.target_type = 'PROFILE' AND a.member_reused = FALSE
            """, nativeQuery = true)
    void markMemberReuse(@Param("mediaId") long mediaId);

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

    @Modifying
    @Query(value = """
            INSERT INTO media_attachment (uuid, media_id, target_type, target_uuid, sort_order, created_at)
            VALUES (:attachmentId, :mediaId, 'POST', :postId, :sortOrder, :now)
            """, nativeQuery = true)
    void insertPostAttachment(
        @Param("mediaId") long mediaId,
        @Param("attachmentId") String attachmentId,
        @Param("postId") String postId,
        @Param("sortOrder") long sortOrder,
        @Param("now") LocalDateTime now
    );
}

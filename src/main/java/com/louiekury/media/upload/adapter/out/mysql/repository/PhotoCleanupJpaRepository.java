package com.louiekury.media.upload.adapter.out.mysql.repository;

import com.louiekury.media.upload.adapter.out.mysql.entity.PhotoCleanupJpaEntity;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PhotoCleanupJpaRepository extends JpaRepository<PhotoCleanupJpaEntity, Long> {
    @Modifying
    @Query(value = """
            INSERT INTO media_photo_cleanup (media_id, source, released_attachment_uuid, released_at)
            SELECT media_id, 'POST_RELEASE', uuid, :releasedAt
            FROM media_attachment
            WHERE media_id = :mediaId AND target_type = 'POST' AND target_uuid = :postId
            """, nativeQuery = true)
    void recordPostPhotoRelease(
        @Param("postId") String postId,
        @Param("mediaId") long mediaId,
        @Param("releasedAt") LocalDateTime releasedAt
    );

    @Modifying
    @Query(value = """
            INSERT INTO media_photo_cleanup (media_id, source, released_at)
            SELECT id, 'EXPLICIT_ABANDON', :now
            FROM media
            WHERE id = :id AND media_usage IN ('MEMBER_PROFILE', 'PET_PROFILE', 'POST_ATTACHMENT')
                AND content_type IN ('image/jpeg', 'image/png', 'image/webp')
            """, nativeQuery = true)
    void recordExplicitPhotoAbandon(@Param("id") long id, @Param("now") LocalDateTime now);

    @Query(value = """
            SELECT m.id AS mediaId, CONVERT(m.object_key USING utf8mb4) AS objectKey
            FROM media_photo_cleanup c
            JOIN media m ON m.id = c.media_id
            WHERE c.source = 'EXPLICIT_ABANDON' AND c.released_at <= :cutoff
                AND (c.claim_until IS NULL OR c.claim_until <= :now)
                AND m.abandoned_at = c.released_at AND m.deleted_at IS NULL
                AND NOT EXISTS (SELECT 1 FROM media_attachment a WHERE a.media_id = m.id)
            ORDER BY COALESCE(c.claim_until, c.released_at), c.media_id
            LIMIT 20
            """, nativeQuery = true)
    List<PhotoCleanupRow> findDueAbandonedPhotos(
        @Param("cutoff") LocalDateTime cutoff,
        @Param("now") LocalDateTime now
    );

    @Modifying
    @Query(value = """
            UPDATE media_photo_cleanup c
            JOIN media m ON m.id = c.media_id
            SET c.claim_until = :claimUntil, c.claim_token = :token
            WHERE c.media_id = :mediaId AND c.source = 'EXPLICIT_ABANDON' AND c.released_at <= :cutoff
                AND (c.claim_until IS NULL OR c.claim_until <= :now)
                AND m.abandoned_at = c.released_at AND m.deleted_at IS NULL
                AND NOT EXISTS (SELECT 1 FROM media_attachment a WHERE a.media_id = m.id)
            """, nativeQuery = true)
    int claimAbandonedPhoto(
        @Param("mediaId") long mediaId,
        @Param("cutoff") LocalDateTime cutoff,
        @Param("now") LocalDateTime now,
        @Param("claimUntil") LocalDateTime claimUntil,
        @Param("token") String token
    );

    @Modifying
    @Query(value = """
            UPDATE media m
            JOIN media_photo_cleanup c ON c.media_id = m.id
            SET m.deleted_at = :deletedAt, m.updated_at = :deletedAt
            WHERE m.id = :mediaId AND c.source = 'EXPLICIT_ABANDON' AND c.claim_token = :token
                AND m.abandoned_at = c.released_at AND m.deleted_at IS NULL
            """, nativeQuery = true)
    void markClaimedPhotoDeleted(
        @Param("mediaId") long mediaId,
        @Param("token") String token,
        @Param("deletedAt") LocalDateTime deletedAt
    );
}

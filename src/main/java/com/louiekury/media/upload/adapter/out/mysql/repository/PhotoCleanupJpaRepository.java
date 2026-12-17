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
            SELECT media_id, :source, uuid, :releasedAt
            FROM media_attachment
            WHERE media_id = :mediaId AND target_type = 'POST' AND target_uuid = :postId
            """, nativeQuery = true)
    void recordPostPhotoRelease(
        @Param("postId") String postId,
        @Param("mediaId") long mediaId,
        @Param("releasedAt") LocalDateTime releasedAt,
        @Param("source") String source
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

    @Modifying
    @Query(value = """
            INSERT INTO media_photo_cleanup
                (media_id, source, released_attachment_uuid, released_at, blocked_profile_offset)
            SELECT m.id, 'MEMBER_RELEASE', a.uuid, :releasedAt,
                CASE WHEN a.member_reused = FALSE THEN COALESCE(p.kafka_offset, -1) END
            FROM media_attachment a JOIN media m ON m.id = a.media_id
            LEFT JOIN member_profile_photo p ON p.account_uuid = m.uploader_uuid
                AND p.last_event_uuid = '00000000-0000-0000-0000-000000000000'
            WHERE a.uuid = :attachment AND a.target_type = 'PROFILE' AND a.target_uuid = :account
                AND m.uploader_uuid = :account AND m.media_usage = 'MEMBER_PROFILE'
                AND m.abandoned_at IS NULL AND m.deleted_at IS NULL
            ON DUPLICATE KEY UPDATE released_at = media_photo_cleanup.released_at
            """, nativeQuery = true)
    void recordMemberRelease(
        @Param("account") String account,
        @Param("attachment") String attachment,
        @Param("releasedAt") LocalDateTime releasedAt
    );

    // Member events and current-profile snapshots arrive on independent topics. A release alone is insufficient.
    String ELIGIBLE = """
            c.released_at <= :cutoff AND (c.claim_until IS NULL OR c.claim_until <= :now)
            AND m.deleted_at IS NULL AND m.content_type IN ('image/jpeg', 'image/png', 'image/webp')
            AND (
                (c.source IN ('EXPLICIT_ABANDON', 'POST_RELEASE_KEYED')
                    AND m.abandoned_at = c.released_at
                    AND NOT EXISTS (SELECT 1 FROM media_attachment a WHERE a.media_id = m.id))
                OR (c.source = 'MEMBER_RELEASE' AND m.media_usage = 'MEMBER_PROFILE'
                    AND EXISTS (
                        SELECT 1 FROM member_profile_photo p
                        WHERE p.account_uuid = m.uploader_uuid AND p.withdrawn = FALSE AND p.kafka_offset >= 0
                            AND p.last_event_uuid = '00000000-0000-0000-0000-000000000000'
                            AND (p.media_uuid IS NULL OR p.media_uuid <> m.uuid)
                    )
                    AND (
                        (m.abandoned_at IS NULL AND EXISTS (
                            SELECT 1 FROM media_attachment a
                            WHERE a.media_id = m.id AND a.target_type = 'PROFILE' AND a.target_uuid = m.uploader_uuid
                                AND a.uuid = c.released_attachment_uuid AND a.member_reused = FALSE
                        ))
                        OR (m.abandoned_at = c.released_at AND c.claim_token IS NOT NULL
                            AND NOT EXISTS (SELECT 1 FROM media_attachment a WHERE a.media_id = m.id))
                    )
                )
            )
            """;

    @Query(value = """
            SELECT m.id AS mediaId, CONVERT(m.object_key USING utf8mb4) AS objectKey
            FROM media_photo_cleanup c
            JOIN media m ON m.id = c.media_id
            WHERE
            """ + ELIGIBLE + """
            ORDER BY COALESCE(c.claim_until, c.released_at), c.media_id
            LIMIT 20
            """, nativeQuery = true)
    List<PhotoCleanupRow> findDueAbandonedPhotos(
        @Param("cutoff") LocalDateTime cutoff,
        @Param("now") LocalDateTime now
    );

    @Query(value = "SELECT id FROM media WHERE id = :mediaId FOR UPDATE", nativeQuery = true)
    Long lockCleanupMedia(@Param("mediaId") long mediaId);

    @Modifying
    @Query(value = """
            UPDATE media_photo_cleanup c
            JOIN media m ON m.id = c.media_id
            SET c.claim_until = :claimUntil, c.claim_token = :token
            WHERE c.media_id = :mediaId AND
            """ + ELIGIBLE, nativeQuery = true)
    int claimAbandonedPhoto(
        @Param("mediaId") long mediaId,
        @Param("cutoff") LocalDateTime cutoff,
        @Param("now") LocalDateTime now,
        @Param("claimUntil") LocalDateTime claimUntil,
        @Param("token") String token
    );

    @Modifying
    @Query(value = """
            UPDATE media m JOIN media_photo_cleanup c ON c.media_id = m.id
            SET m.abandoned_at = c.released_at, m.updated_at = :now
            WHERE m.id = :mediaId AND c.source = 'MEMBER_RELEASE' AND m.abandoned_at IS NULL
            """, nativeQuery = true)
    int abandonClaimedMemberPhoto(@Param("mediaId") long mediaId, @Param("now") LocalDateTime now);

    @Modifying
    @Query(value = """
            DELETE a FROM media_attachment a JOIN media_photo_cleanup c ON c.media_id = a.media_id
            WHERE a.media_id = :mediaId AND a.uuid = c.released_attachment_uuid
                AND a.target_type = 'PROFILE' AND a.member_reused = FALSE
            """, nativeQuery = true)
    int detachClaimedMemberPhoto(@Param("mediaId") long mediaId);

    @Modifying
    @Query(value = """
            UPDATE media m
            JOIN media_photo_cleanup c ON c.media_id = m.id
            SET m.deleted_at = :deletedAt, m.updated_at = :deletedAt
            WHERE m.id = :mediaId AND c.source IN ('EXPLICIT_ABANDON', 'POST_RELEASE_KEYED', 'MEMBER_RELEASE')
                AND c.claim_token = :token
                AND m.abandoned_at = c.released_at AND m.deleted_at IS NULL
            """, nativeQuery = true)
    void markClaimedPhotoDeleted(
        @Param("mediaId") long mediaId,
        @Param("token") String token,
        @Param("deletedAt") LocalDateTime deletedAt
    );
}

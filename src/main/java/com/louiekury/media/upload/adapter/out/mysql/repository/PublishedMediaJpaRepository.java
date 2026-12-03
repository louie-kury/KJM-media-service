package com.louiekury.media.upload.adapter.out.mysql.repository;

import com.louiekury.media.upload.adapter.out.mysql.entity.PublishedMediaJpaEntity;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public interface PublishedMediaJpaRepository extends JpaRepository<PublishedMediaJpaEntity, Long> {
    @Query(value = """
            SELECT m.id, m.uuid AS publicId, m.uploader_uuid AS uploaderId,
                CONVERT(m.object_key USING utf8mb4) AS objectKey, m.media_usage AS mediaUsage,
                m.file_name AS fileName, m.content_type AS contentType, m.file_size AS fileSize,
                m.created_at AS createdAt, m.abandoned_at AS abandonedAt, a.target_type AS targetType,
                a.target_uuid AS targetId
            FROM media m
            JOIN upload_job j ON j.job_uuid = m.upload_job_uuid AND CAST(j.status AS BINARY) = 'COMPLETED'
            LEFT JOIN media_attachment a ON a.media_id = m.id
            WHERE m.uuid = :uuid AND m.deleted_at IS NULL AND CAST(m.media_usage AS BINARY) IN
                ('MEMBER_PROFILE', 'PET_PROFILE', 'POST_ATTACHMENT', 'HEALTH_ATTACHMENT', 'CONSULTATION_ATTACHMENT')
            """, nativeQuery = true)
    Optional<PublishedMediaAccessRow> findAccessRow(@Param("uuid") String uuid);

    @Query(value = "SELECT id FROM media WHERE uuid = :uuid FOR UPDATE", nativeQuery = true)
    Optional<Long> lockMediaId(@Param("uuid") String uuid);

    @Modifying
    @Query(value = "UPDATE media SET abandoned_at = :now, updated_at = :now WHERE id = :id", nativeQuery = true)
    void markAbandoned(@Param("id") long id, @Param("now") LocalDateTime now);

    @Modifying
    @Query(value = """
            INSERT INTO media_attachment (uuid, media_id, target_type, target_uuid, created_at)
            VALUES (:attachmentId, :mediaId, 'POST', :postId, :now)
            """, nativeQuery = true)
    void insertPostAttachment(
        @Param("mediaId") long mediaId,
        @Param("attachmentId") String attachmentId,
        @Param("postId") String postId,
        @Param("now") LocalDateTime now
    );

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    Optional<PublishedMediaJpaEntity> findByUploadJobId(byte[] uploadJobId);

    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query(value = """
            INSERT INTO media (
                uuid, uploader_uuid, upload_job_uuid, object_key, media_usage, file_name,
                content_type, file_size, created_at, updated_at
            )
            SELECT :uuid, BIN_TO_UUID(uploader_uuid), job_uuid, object_key, media_usage, file_name,
                content_type, file_size, :createdAt, :createdAt
            FROM upload_job
            WHERE job_uuid = :jobId AND CAST(status AS BINARY) = 'COMPLETED' AND idempotency_key IS NOT NULL
            ON DUPLICATE KEY UPDATE id = media.id
            """, nativeQuery = true)
    int insertCompletedUpload(
        @Param("jobId") byte[] jobId,
        @Param("uuid") String uuid,
        @Param("createdAt") LocalDateTime createdAt
    );

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    @Query(value = """
            SELECT m.* FROM media m
            JOIN upload_job j ON j.job_uuid = m.upload_job_uuid AND j.idempotency_key IS NULL
            JOIN direct_upload_session d ON d.upload_uuid = j.job_uuid
                AND d.uploader_uuid = j.uploader_uuid AND BIN_TO_UUID(d.uploader_uuid) = m.uploader_uuid
            WHERE j.job_uuid = :jobId AND d.completed_at IS NOT NULL AND CAST(j.status AS BINARY) = 'COMPLETED'
                AND CAST(j.media_usage AS BINARY) = 'POST_ATTACHMENT'
            """, nativeQuery = true)
    Optional<PublishedMediaJpaEntity> findPublishedDirectUpload(@Param("jobId") byte[] jobId);

    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query(value = """
            INSERT INTO media (
                uuid, uploader_uuid, upload_job_uuid, object_key, media_usage, file_name,
                content_type, file_size, created_at, updated_at
            )
            SELECT :uuid, BIN_TO_UUID(j.uploader_uuid), j.job_uuid, j.object_key, j.media_usage, j.file_name,
                j.content_type, j.file_size, :createdAt, :createdAt
            FROM upload_job j
            JOIN direct_upload_session d ON d.upload_uuid = j.job_uuid AND d.uploader_uuid = j.uploader_uuid
                AND CAST(d.file_name AS BINARY) = CAST(j.file_name AS BINARY)
                AND CAST(d.content_type AS BINARY) = CAST(j.content_type AS BINARY) AND d.size_bytes = j.file_size
            WHERE j.job_uuid = :jobId AND d.completed_at IS NOT NULL AND CAST(j.status AS BINARY) = 'COMPLETED'
                AND CAST(j.media_usage AS BINARY) = 'POST_ATTACHMENT' AND j.idempotency_key IS NULL
            ON DUPLICATE KEY UPDATE id = media.id
            """, nativeQuery = true)
    int insertCompletedDirectUpload(
        @Param("jobId") byte[] jobId,
        @Param("uuid") String uuid,
        @Param("createdAt") LocalDateTime createdAt
    );
}

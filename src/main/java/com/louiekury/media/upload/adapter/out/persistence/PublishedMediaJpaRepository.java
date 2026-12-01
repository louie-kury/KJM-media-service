package com.louiekury.media.upload.adapter.out.persistence;

import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public interface PublishedMediaJpaRepository extends JpaRepository<PublishedMediaJpaEntity, Long> {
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
}

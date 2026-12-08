package com.louiekury.media.upload.adapter.out.mysql.repository;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.adapter.out.mysql.UploadJobWriteFailure;
import com.louiekury.media.upload.adapter.out.mysql.entity.UploadJobJpaEntity;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@NoRepositoryBean
public interface UploadJobJpaRepository extends JpaRepository<UploadJobJpaEntity, byte[]> {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    default void insert(UploadJobJpaEntity entity, Consumer<BusinessException> recordFailure) {
        try {
            saveAndFlush(entity);
        } catch (DataAccessException error) {
            BusinessException failure = UploadJobWriteFailure.atFlush(error);
            recordFailure.accept(failure);
            throw failure;
        }
    }

    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query(value = """
            INSERT INTO upload_job (
                job_uuid, object_key, uploader_uuid, media_usage, status, created_at, updated_at,
                file_name, content_type, file_size, checksum_sha256, idempotency_key
            )
            VALUES (
                :#{#entity.id}, :#{#entity.objectKey}, :#{#entity.uploaderId}, :#{#entity.usage},
                'PREPARED', :#{#entity.createdAt}, :#{#entity.updatedAt}, :#{#entity.fileName},
                :#{#entity.contentType}, :#{#entity.fileSizeBytes}, :#{#entity.checksumSha256},
                :#{#entity.idempotencyKey}
            )
            ON DUPLICATE KEY UPDATE job_uuid = upload_job.job_uuid
            """, nativeQuery = true)
    void reserveRequest(@Param("entity") UploadJobJpaEntity entity);

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    default int complete(
        UploadJobJpaEntity expected,
        LocalDateTime completedAt,
        Consumer<BusinessException> recordFailure
    ) {
        try {
            return updateCompletion(expected, completedAt);
        } catch (DataAccessException error) {
            var failure = new BusinessException(ErrorCode.UPLOAD_JOB_WRITE_FAILED, error);
            recordFailure.accept(failure);
            throw failure;
        }
    }

    @Modifying
    @Query(value = """
            UPDATE upload_job SET status = 'COMPLETED', updated_at = :completedAt
            WHERE job_uuid = :#{#expected.id} AND CAST(status AS BINARY) = 'PREPARED'
              AND object_key = :#{#expected.objectKey} AND uploader_uuid = :#{#expected.uploaderId}
              AND CAST(media_usage AS BINARY) = CAST(:#{#expected.usage} AS BINARY)
              AND created_at = :#{#expected.createdAt} AND updated_at = :#{#expected.updatedAt}
              AND CAST(file_name AS BINARY) = CAST(:#{#expected.fileName} AS BINARY)
              AND CAST(content_type AS BINARY) = CAST(:#{#expected.contentType} AS BINARY)
              AND file_size = :#{#expected.fileSizeBytes} AND checksum_sha256 = :#{#expected.checksumSha256}
              AND (idempotency_key <=> :#{#expected.idempotencyKey}) AND storage_rejected = FALSE
            """, nativeQuery = true)
    int updateCompletion(
        @Param("expected") UploadJobJpaEntity expected,
        @Param("completedAt") LocalDateTime completedAt
    );

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    Optional<UploadJobJpaEntity> findByUploaderIdAndIdempotencyKey(byte[] uploaderId, byte[] idempotencyKey);

    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query(value = """
            UPDATE upload_job SET storage_rejected = TRUE
            WHERE job_uuid = :jobId AND CAST(status AS BINARY) = 'PREPARED' AND idempotency_key IS NOT NULL
            """, nativeQuery = true)
    int markStorageRejected(@Param("jobId") byte[] jobId);

    // 검사 도중 완료·거절되거나 더 최근 결과가 저장될 수 있으므로 갱신 시점에 다시 확인한다.
    @Modifying
    @Query(value = """
            UPDATE upload_job SET last_rechecked_at = :observedAt, last_recheck_reason = :reason
            WHERE job_uuid = :jobId AND status = 'PREPARED' AND storage_rejected = FALSE
              AND (last_rechecked_at IS NULL OR last_rechecked_at < :observedAt)
            """, nativeQuery = true)
    int updateRecoveryObservation(
        @Param("jobId") byte[] jobId,
        @Param("reason") String reason,
        @Param("observedAt") LocalDateTime observedAt
    );

    @Query(value = """
            SELECT * FROM upload_job WHERE status = 'PREPARED' AND storage_rejected = FALSE AND updated_at <= :cutoff
            ORDER BY updated_at, job_uuid
            """, nativeQuery = true)
    List<UploadJobJpaEntity> getPreparedBefore(@Param("cutoff") LocalDateTime cutoff, Pageable pageable);

    @Query(value = """
            SELECT * FROM upload_job WHERE status = 'PREPARED' AND storage_rejected = FALSE AND updated_at <= :cutoff
              AND (updated_at > :cursorTime OR (updated_at = :cursorTime AND job_uuid > :cursorId))
            ORDER BY updated_at, job_uuid
            """, nativeQuery = true)
    List<UploadJobJpaEntity> getPreparedAfter(
        @Param("cutoff") LocalDateTime cutoff,
        @Param("cursorTime") LocalDateTime cursorTime,
        @Param("cursorId") byte[] cursorId,
        Pageable pageable
    );
}

package com.louiekury.media.upload.adapter.out.persistence;

import com.louiekury.media.domain.exception.BusinessException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Consumer;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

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

    @Query(value = """
            SELECT * FROM upload_job WHERE status = 'PREPARED' AND updated_at <= :cutoff
            ORDER BY updated_at, job_uuid
            """, nativeQuery = true)
    List<UploadJobJpaEntity> getPreparedBefore(@Param("cutoff") LocalDateTime cutoff, Pageable pageable);

    @Query(value = """
            SELECT * FROM upload_job WHERE status = 'PREPARED' AND updated_at <= :cutoff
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

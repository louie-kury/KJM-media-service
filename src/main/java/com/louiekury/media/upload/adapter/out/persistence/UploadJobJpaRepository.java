package com.louiekury.media.upload.adapter.out.persistence;

import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UploadJobJpaRepository extends JpaRepository<UploadJobJpaEntity, byte[]> {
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
    List<UploadJobJpaEntity> getPreparedAfter(@Param("cutoff") LocalDateTime cutoff,
            @Param("cursorTime") LocalDateTime cursorTime, @Param("cursorId") byte[] cursorId,
            Pageable pageable);
}

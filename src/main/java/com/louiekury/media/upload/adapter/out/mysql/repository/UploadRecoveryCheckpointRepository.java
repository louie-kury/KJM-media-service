package com.louiekury.media.upload.adapter.out.mysql.repository;

import com.louiekury.media.upload.adapter.out.mysql.entity.UploadRecoveryCheckpointEntity;
import java.time.LocalDateTime;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.data.repository.query.Param;

@NoRepositoryBean
public interface UploadRecoveryCheckpointRepository extends JpaRepository<UploadRecoveryCheckpointEntity, Integer> {
    @Modifying
    @Query("""
            UPDATE UploadRecoveryCheckpointEntity checkpoint
            SET checkpoint.version = checkpoint.version + 1, checkpoint.cutoffAt = :cutoff,
                checkpoint.cursorUpdatedAt = :cursorUpdatedAt, checkpoint.cursorJobId = :cursorJobId
            WHERE checkpoint.id = :id AND checkpoint.version = :expectedVersion
            """)
    int updatePosition(
        @Param("id") int id,
        @Param("expectedVersion") long expectedVersion,
        @Param("cutoff") LocalDateTime cutoff,
        @Param("cursorUpdatedAt") LocalDateTime cursorUpdatedAt,
        @Param("cursorJobId") byte[] cursorJobId
    );
}

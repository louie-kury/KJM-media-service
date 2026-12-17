package com.louiekury.media.upload.adapter.out.mysql.repository;

import com.louiekury.media.upload.adapter.out.mysql.entity.PostAttachmentOperationJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PostAttachmentOperationJpaRepository extends JpaRepository<PostAttachmentOperationJpaEntity, String> {
    @Modifying
    @Query(value = """
            INSERT INTO post_attachment_operation (operation_key, request_hash) VALUES (:key, SHA2(:request, 256))
            ON DUPLICATE KEY UPDATE operation_key = :key
            """, nativeQuery = true)
    void lockOperation(@Param("key") String key, @Param("request") String request);

    @Query(value = """
            SELECT CASE WHEN request_hash = SHA2(:request, 256) THEN COALESCE(outcome, 'NEW')
                        ELSE 'IDEMPOTENCY_CONFLICT' END
            FROM post_attachment_operation WHERE operation_key = :key FOR UPDATE
            """, nativeQuery = true)
    String readOutcome(@Param("key") String key, @Param("request") String request);

    @Modifying
    @Query(value = """
            UPDATE post_attachment_operation SET outcome = :outcome
            WHERE operation_key = :key AND outcome IS NULL
            """, nativeQuery = true)
    int complete(@Param("key") String key, @Param("outcome") String outcome);
}

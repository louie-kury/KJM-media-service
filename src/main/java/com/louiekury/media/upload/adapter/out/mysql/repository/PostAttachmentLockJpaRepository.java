package com.louiekury.media.upload.adapter.out.mysql.repository;

import com.louiekury.media.upload.adapter.out.mysql.entity.PostAttachmentLockJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PostAttachmentLockJpaRepository extends JpaRepository<PostAttachmentLockJpaEntity, String> {
    @Modifying
    @Query(value = """
            INSERT INTO post_attachment_lock (post_uuid) VALUES (:postId)
            ON DUPLICATE KEY UPDATE post_uuid = :postId
            """, nativeQuery = true)
    void lockPostAttachments(@Param("postId") String postId);

    @Modifying
    @Query(value = "UPDATE post_attachment_lock SET retained = TRUE WHERE post_uuid = :postId", nativeQuery = true)
    void retainPostAttachments(@Param("postId") String postId);

    @Query(value = """
            SELECT CAST(retained AS UNSIGNED) FROM post_attachment_lock WHERE post_uuid = :postId FOR UPDATE
            """, nativeQuery = true)
    Number readPostAttachmentRetained(@Param("postId") String postId);
}

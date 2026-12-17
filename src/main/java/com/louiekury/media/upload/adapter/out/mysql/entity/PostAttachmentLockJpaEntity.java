package com.louiekury.media.upload.adapter.out.mysql.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Table(name = "post_attachment_lock")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PostAttachmentLockJpaEntity {
    @Id
    @Column(name = "post_uuid", length = 36)
    private String postUuid;

    @Column(nullable = false)
    private boolean retained;
}

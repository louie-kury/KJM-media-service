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
@Table(name = "post_attachment_operation")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PostAttachmentOperationJpaEntity {
    @Id
    @Column(name = "operation_key", length = 128)
    private String operationKey;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Column(length = 32)
    private String outcome;
}

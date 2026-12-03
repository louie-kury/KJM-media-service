package com.louiekury.media.upload.adapter.out.mysql.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.domain.Persistable;

@Getter
@Entity
@Table(name = "upload_job")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UploadJobJpaEntity implements Persistable<byte[]> {
    @Id
    @Column(name = "job_uuid", nullable = false, columnDefinition = "BINARY(16)")
    private byte[] jobId;
    @Column(name = "object_key", nullable = false, columnDefinition = "VARBINARY(1024)")
    private byte[] objectKey;
    @Column(name = "uploader_uuid", nullable = false, columnDefinition = "BINARY(16)")
    private byte[] uploaderId;
    @Column(name = "media_usage", nullable = false, length = 32)
    private String usage;
    @Column(name = "status", nullable = false, length = 16)
    private String status;
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
    @Column(name = "file_name", length = 255)
    private String fileName;
    @Column(name = "content_type", length = 100)
    private String contentType;
    @Column(name = "file_size")
    private Long fileSizeBytes;
    @Column(name = "checksum_sha256", columnDefinition = "VARBINARY(32)")
    private byte[] checksumSha256;
    @Column(name = "idempotency_key", columnDefinition = "VARBINARY(128)")
    private byte[] idempotencyKey;
    @Column(name = "storage_rejected", nullable = false)
    private boolean storageRejected;
    @Transient
    private boolean newEntity = true;

    public UploadJobJpaEntity(
        byte[] jobId,
        byte[] objectKey,
        byte[] uploaderId,
        String usage,
        String status,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        String fileName,
        String contentType,
        Long fileSizeBytes
    ) {
        this(
            jobId,
            objectKey,
            uploaderId,
            usage,
            status,
            createdAt,
            updatedAt,
            fileName,
            contentType,
            fileSizeBytes,
            null
        );
    }

    public UploadJobJpaEntity(
        byte[] jobId,
        byte[] objectKey,
        byte[] uploaderId,
        String usage,
        String status,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        String fileName,
        String contentType,
        Long fileSizeBytes,
        byte[] checksumSha256
    ) {
        this(
            jobId,
            objectKey,
            uploaderId,
            usage,
            status,
            createdAt,
            updatedAt,
            fileName,
            contentType,
            fileSizeBytes,
            checksumSha256,
            null,
            false
        );
    }

    public UploadJobJpaEntity(
        byte[] jobId,
        byte[] objectKey,
        byte[] uploaderId,
        String usage,
        String status,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        String fileName,
        String contentType,
        Long fileSizeBytes,
        byte[] checksumSha256,
        byte[] idempotencyKey,
        boolean storageRejected
    ) {
        this.jobId = jobId;
        this.objectKey = objectKey;
        this.uploaderId = uploaderId;
        this.usage = usage;
        this.status = status;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.fileName = fileName;
        this.contentType = contentType;
        this.fileSizeBytes = fileSizeBytes;
        this.checksumSha256 = checksumSha256;
        this.idempotencyKey = idempotencyKey;
        this.storageRejected = storageRejected;
    }

    @Override
    public byte[] getId() {
        return jobId;
    }

    @Override
    public boolean isNew() {
        return newEntity;
    }

    @PostLoad
    @PostPersist
    void markPersisted() {
        newEntity = false;
    }

}

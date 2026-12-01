package com.louiekury.media.upload.domain;

import com.louiekury.media.shared.MediaUsage;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public class UploadJob {
    public static final String PREPARED = "PREPARED";
    public static final String COMPLETED = "COMPLETED";

    private final UUID jobId;
    private final String objectKey;
    private final UUID uploaderId;
    private final MediaUsage usage;
    private final Instant createdAt;
    private final Instant updatedAt;
    private final String fileName;
    private final String contentType;
    private final Long fileSizeBytes;
    private final String status;
    private final String checksumSha256;

    public UploadJob(
        UUID jobId,
        String objectKey,
        UUID uploaderId,
        MediaUsage usage,
        Instant createdAt,
        Instant updatedAt
    ) {
        this(jobId, objectKey, uploaderId, usage, createdAt, updatedAt, null, null, null);
    }

    public UploadJob(
        UUID jobId,
        String objectKey,
        UUID uploaderId,
        MediaUsage usage,
        Instant createdAt,
        Instant updatedAt,
        String fileName,
        String contentType,
        Long fileSizeBytes
    ) {
        this(jobId, objectKey, uploaderId, usage, createdAt, updatedAt, fileName, contentType, fileSizeBytes, null);
    }

    public UploadJob(
        UUID jobId,
        String objectKey,
        UUID uploaderId,
        MediaUsage usage,
        Instant createdAt,
        Instant updatedAt,
        String fileName,
        String contentType,
        Long fileSizeBytes,
        String checksumSha256
    ) {
        this(
            jobId,
            objectKey,
            uploaderId,
            usage,
            createdAt,
            updatedAt,
            fileName,
            contentType,
            fileSizeBytes,
            checksumSha256,
            PREPARED
        );
    }

    public UploadJob(
        UUID jobId,
        String objectKey,
        UUID uploaderId,
        MediaUsage usage,
        Instant createdAt,
        Instant updatedAt,
        String fileName,
        String contentType,
        Long fileSizeBytes,
        String checksumSha256,
        String status
    ) {
        this.jobId = jobId;
        this.uploaderId = uploaderId;
        this.usage = usage;
        this.objectKey = objectKey;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.fileName = fileName;
        this.contentType = contentType;
        this.fileSizeBytes = fileSizeBytes;
        this.checksumSha256 = checksumSha256;
        this.status = status;
    }

    public UUID getJobId() {
        return jobId;
    }

    public String getObjectKey() {
        return objectKey;
    }

    public UUID getUploaderId() {
        return uploaderId;
    }

    public MediaUsage getUsage() {
        return usage;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public String getFileName() {
        return fileName;
    }

    public String getContentType() {
        return contentType;
    }

    public Long getFileSizeBytes() {
        return fileSizeBytes;
    }

    public String getStatus() {
        return status;
    }

    public String getChecksumSha256() {
        return checksumSha256;
    }

    public boolean isCompleted() {
        return COMPLETED.equals(status);
    }

    public boolean hasSamePreparation(UploadJob other) {
        return jobId.equals(other.jobId) && objectKey.equals(other.objectKey) && uploaderId.equals(other.uploaderId)
            && usage == other.usage && createdAt.equals(other.createdAt) && Objects.equals(fileName, other.fileName)
            && Objects.equals(contentType, other.contentType) && Objects.equals(fileSizeBytes, other.fileSizeBytes)
            && Objects.equals(checksumSha256, other.checksumSha256);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof UploadJob job)) {
            return false;
        }
        return hasSamePreparation(job) && updatedAt.equals(job.updatedAt) && status.equals(job.status);
    }

    @Override
    public int hashCode() {
        return Objects
            .hash(
                jobId,
                objectKey,
                uploaderId,
                usage,
                createdAt,
                updatedAt,
                fileName,
                contentType,
                fileSizeBytes,
                checksumSha256,
                status
            );
    }
}

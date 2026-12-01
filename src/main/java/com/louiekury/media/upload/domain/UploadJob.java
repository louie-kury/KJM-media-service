package com.louiekury.media.upload.domain;

import com.louiekury.media.shared.MediaUsage;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public class UploadJob {
    private final UUID jobId;
    private final String objectKey;
    private final UUID uploaderId;
    private final MediaUsage usage;
    private final Instant createdAt;
    private final Instant updatedAt;
    private final String fileName;
    private final String contentType;
    private final Long fileSizeBytes;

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
        this.jobId = jobId;
        this.uploaderId = uploaderId;
        this.usage = usage;
        this.objectKey = objectKey;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.fileName = fileName;
        this.contentType = contentType;
        this.fileSizeBytes = fileSizeBytes;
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
        return "PREPARED";
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof UploadJob job)) {
            return false;
        }
        return jobId.equals(job.jobId) && objectKey.equals(job.objectKey) && uploaderId.equals(job.uploaderId)
            && usage == job.usage && createdAt.equals(job.createdAt) && updatedAt.equals(job.updatedAt)
            && Objects.equals(fileName, job.fileName) && Objects.equals(contentType, job.contentType)
            && Objects.equals(fileSizeBytes, job.fileSizeBytes);
    }

    @Override
    public int hashCode() {
        return Objects
            .hash(jobId, objectKey, uploaderId, usage, createdAt, updatedAt, fileName, contentType, fileSizeBytes);
    }
}

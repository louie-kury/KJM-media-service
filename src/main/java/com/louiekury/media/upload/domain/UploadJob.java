package com.louiekury.media.upload.domain;

import com.louiekury.media.validation.domain.MediaUsage;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

public record UploadJob(UUID jobId, String objectKey, UUID uploaderId, MediaUsage usage,
                        Instant createdAt, Instant updatedAt, String fileName, String contentType, Long fileSize) {
    public UploadJob(UUID jobId, String objectKey, UUID uploaderId, MediaUsage usage, Instant createdAt, Instant updatedAt) {
        this(jobId, objectKey, uploaderId, usage, createdAt, updatedAt, null, null, null);
    }

    public UploadJob {
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(uploaderId, "uploaderId");
        Objects.requireNonNull(usage, "usage");
        validateObjectKey(objectKey);
        validateTime(createdAt);
        validateTime(updatedAt);
        if (fileName != null || contentType != null || fileSize != null) {
            validateFileName(fileName);
            if (contentType == null || contentType.isBlank() || contentType.length() > 100
                    || fileSize == null || fileSize <= 0) {
                throw new IllegalArgumentException("invalid upload file metadata");
            }
        }
    }

    public static void validateObjectKey(String objectKey) {
        Objects.requireNonNull(objectKey, "objectKey");
        if (objectKey.isBlank() || objectKey.getBytes(StandardCharsets.UTF_8).length > 1024
                || objectKey.codePoints().anyMatch(Character::isISOControl)
                || !StandardCharsets.UTF_8.newEncoder().canEncode(objectKey)) {
            throw new IllegalArgumentException("invalid object key");
        }
    }

    public static void validateFileName(String fileName) {
        if (fileName == null || fileName.isBlank() || fileName.codePointCount(0, fileName.length()) > 255
                || !StandardCharsets.UTF_8.newEncoder().canEncode(fileName)) {
            throw new IllegalArgumentException("invalid file name");
        }
    }

    public static void validateTime(Instant time) {
        Objects.requireNonNull(time, "time");
        if (time.getNano() % 1000 != 0) throw new IllegalArgumentException("time must use microsecond precision");
        try {
            int year = LocalDateTime.ofInstant(time, ZoneOffset.UTC).getYear();
            if (year < 1000 || year > 9999) throw new IllegalArgumentException("time outside MySQL DATETIME range");
        } catch (java.time.DateTimeException e) {
            throw new IllegalArgumentException("time outside MySQL DATETIME range", e);
        }
    }

    public String status() { return "PREPARED"; }
}

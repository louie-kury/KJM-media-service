package com.louiekury.media.upload.application;

import com.louiekury.media.upload.domain.UploadJob;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

public final class UploadJobValidator {
    private UploadJobValidator() {
    }

    public static void validate(UploadJob job) {
        Objects.requireNonNull(job, "job");
        Objects.requireNonNull(job.getJobId(), "jobId");
        Objects.requireNonNull(job.getUploaderId(), "uploaderId");
        Objects.requireNonNull(job.getUsage(), "usage");
        validateObjectKey(job.getObjectKey());
        validateTime(job.getCreatedAt());
        validateTime(job.getUpdatedAt());
        if (job.getFileName() != null || job.getContentType() != null || job.getFileSizeBytes() != null) {
            validateFileName(job.getFileName());
            if (job.getContentType() == null || job.getContentType().isBlank()
                    || job.getContentType().length() > 100
                    || job.getFileSizeBytes() == null || job.getFileSizeBytes() <= 0) {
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
        if (time.getNano() % 1000 != 0) {
            throw new IllegalArgumentException("time must use microsecond precision");
        }
        try {
            int year = LocalDateTime.ofInstant(time, ZoneOffset.UTC).getYear();
            if (year < 1000 || year > 9999) {
                throw new IllegalArgumentException("time outside MySQL DATETIME range");
            }
        } catch (java.time.DateTimeException error) {
            throw new IllegalArgumentException("time outside MySQL DATETIME range", error);
        }
    }
}

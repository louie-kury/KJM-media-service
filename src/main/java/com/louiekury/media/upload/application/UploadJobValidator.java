package com.louiekury.media.upload.application;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.domain.UploadJob;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

public final class UploadJobValidator {
    private UploadJobValidator() {
    }

    private static void requireInput(Object value, String field) {
        if (value == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, field + " is required");
        }
    }

    public static void validate(UploadJob job) {
        requireInput(job, "job");
        requireInput(job.getJobId(), "jobId");
        requireInput(job.getUploaderId(), "uploaderId");
        requireInput(job.getUsage(), "usage");
        validateObjectKey(job.getObjectKey());
        validateTime(job.getCreatedAt());
        validateTime(job.getUpdatedAt());
        if (job.getFileName() != null || job.getContentType() != null || job.getFileSizeBytes() != null) {
            validateFileName(job.getFileName());
            if (job.getContentType() == null || job.getContentType().isBlank()
                    || job.getContentType().length() > 100
                    || job.getFileSizeBytes() == null || job.getFileSizeBytes() <= 0) {
                throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "invalid upload file metadata");
            }
        }
    }

    public static void validateObjectKey(String objectKey) {
        requireInput(objectKey, "objectKey");
        if (objectKey.isBlank() || objectKey.getBytes(StandardCharsets.UTF_8).length > 1024
                || objectKey.codePoints().anyMatch(Character::isISOControl)
                || !StandardCharsets.UTF_8.newEncoder().canEncode(objectKey)) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "invalid object key");
        }
    }

    public static void validateFileName(String fileName) {
        if (fileName == null || fileName.isBlank() || fileName.codePointCount(0, fileName.length()) > 255
                || !StandardCharsets.UTF_8.newEncoder().canEncode(fileName)) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "invalid file name");
        }
    }

    public static void validateTime(Instant time) {
        validateTime(time, ErrorCode.INVALID_UPLOAD_INPUT);
    }

    public static void validateTime(Instant time, ErrorCode code) {
        if (time == null) {
            throw new BusinessException(code, "time is required");
        }
        if (time.getNano() % 1000 != 0) {
            throw new BusinessException(code, "time must use microsecond precision");
        }
        try {
            int year = LocalDateTime.ofInstant(time, ZoneOffset.UTC).getYear();
            if (year < 1000 || year > 9999) {
                throw new BusinessException(code, "time outside MySQL DATETIME range");
            }
        } catch (java.time.DateTimeException error) {
            throw new BusinessException(code, "time outside MySQL DATETIME range", error);
        }
    }
}

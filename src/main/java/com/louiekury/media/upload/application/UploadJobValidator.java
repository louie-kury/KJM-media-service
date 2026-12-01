package com.louiekury.media.upload.application;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.domain.UploadJob;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.regex.Pattern;

public final class UploadJobValidator {
    private static final Pattern IDEMPOTENCY_KEY_PATTERN = Pattern.compile("[A-Za-z0-9._-]{1,128}");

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
        if (!UploadJob.PREPARED.equals(job.getStatus()) && !job.isCompleted()) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "invalid upload job status");
        }
        String checksum = job.getChecksumSha256();
        String idempotencyKey = job.getIdempotencyKey();
        if (idempotencyKey != null) {
            validateIdempotencyKey(idempotencyKey);
        }
        if (job.isStorageRejected() && (idempotencyKey == null || job.isCompleted())) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "invalid upload storage rejection");
        }
        if (job.isCompleted() || checksum != null || idempotencyKey != null) {
            validateChecksum(checksum);
            requireInput(job.getFileName(), "fileName");
        }
        if (job.getFileName() != null || job.getContentType() != null || job.getFileSizeBytes() != null) {
            validateFileName(job.getFileName());
            if (job.getContentType() == null || job.getContentType().isBlank() || job.getContentType().length() > 100
                || job.getFileSizeBytes() == null || job.getFileSizeBytes() <= 0) {
                throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "invalid upload file metadata");
            }
        }
    }

    public static void validateIdempotencyKey(String value) {
        if (value == null || !IDEMPOTENCY_KEY_PATTERN.matcher(value).matches()) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "invalid Idempotency-Key");
        }
    }

    private static void validateChecksum(String checksum) {
        requireInput(checksum, "checksumSha256");
        try {
            byte[] bytes = Base64.getDecoder().decode(checksum);
            if (bytes.length == 32 && Base64.getEncoder().encodeToString(bytes).equals(checksum)) {
                return;
            }
        } catch (IllegalArgumentException error) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "invalid SHA-256 checksum", error);
        }
        throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "invalid SHA-256 checksum");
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

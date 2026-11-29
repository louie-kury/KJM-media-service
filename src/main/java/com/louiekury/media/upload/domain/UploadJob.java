package com.louiekury.media.upload.domain;

import com.louiekury.media.validation.domain.MediaUsage;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

public record UploadJob(UUID jobId, String objectKey, UUID uploaderId, MediaUsage usage,
                        Instant createdAt, Instant updatedAt) {
    public UploadJob {
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(uploaderId, "uploaderId");
        Objects.requireNonNull(usage, "usage");
        Objects.requireNonNull(objectKey, "objectKey");
        if (objectKey.isBlank() || objectKey.getBytes(StandardCharsets.UTF_8).length > 1024
                || objectKey.codePoints().anyMatch(Character::isISOControl)
                || !StandardCharsets.UTF_8.newEncoder().canEncode(objectKey)) {
            throw new IllegalArgumentException("invalid object key");
        }
        validateTime(createdAt);
        validateTime(updatedAt);
    }

    private static void validateTime(Instant time) {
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

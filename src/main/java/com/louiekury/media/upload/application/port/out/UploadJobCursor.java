package com.louiekury.media.upload.application.port.out;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record UploadJobCursor(Instant updatedAt, UUID jobId) {
    public UploadJobCursor {
        Objects.requireNonNull(updatedAt, "updatedAt");
        Objects.requireNonNull(jobId, "jobId");
        if (updatedAt.getNano() % 1000 != 0) {
            throw new IllegalArgumentException("cursor time must use microsecond precision");
        }
    }
}

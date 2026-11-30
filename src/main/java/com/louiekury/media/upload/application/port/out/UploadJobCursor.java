package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.domain.UploadJob;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record UploadJobCursor(Instant updatedAt, UUID jobId) {
    public UploadJobCursor {
        Objects.requireNonNull(updatedAt, "updatedAt");
        Objects.requireNonNull(jobId, "jobId");
        UploadJob.validateTime(updatedAt);
    }
}

package com.louiekury.media.upload.application.model;

import com.louiekury.media.upload.application.UploadJobValidator;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class UploadJobCursor {
    private final Instant updatedAt;
    private final UUID jobId;

    public static UploadJobCursor of(Instant updatedAt, UUID jobId) {
        Objects.requireNonNull(updatedAt, "updatedAt");
        Objects.requireNonNull(jobId, "jobId");
        UploadJobValidator.validateTime(updatedAt);
        return builder().updatedAt(updatedAt).jobId(jobId).build();
    }
}

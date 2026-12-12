package com.louiekury.media.upload.application.model;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public class DirectUploadCleanupClaim {
    private static final List<Duration> RETRY_DELAYS = List
        .of(Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ofSeconds(60));

    private final UUID uploadId;
    private final UUID token;
    private final String objectKey;
    private final int failures;

    public Instant nextRetryAt(Instant now) {
        return failures < RETRY_DELAYS.size() ? now.plus(RETRY_DELAYS.get(failures)) : null;
    }
}

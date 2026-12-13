package com.louiekury.media.upload.application.model;

import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public class DirectUploadSession {
    private final UUID id;
    private final UUID uploaderId;
    private final String idempotencyKey;
    private final String fileName;
    private final String contentType;
    private final long sizeBytes;
    private final Instant createdAt;
    private final Instant expiresAt;
    private final UUID leaseToken;
    private final Instant leaseUntil;
    private final Instant completedAt;
    private final ErrorCode rejection;
    private final String objectKey;
    private final boolean cleanupStarted;
    private final MediaUsage usage;

    public DirectUploadSession(
        UUID id,
        UUID uploaderId,
        String idempotencyKey,
        String fileName,
        String contentType,
        long sizeBytes,
        Instant createdAt,
        Instant expiresAt,
        UUID leaseToken,
        Instant leaseUntil,
        Instant completedAt,
        ErrorCode rejection,
        String objectKey,
        boolean cleanupStarted
    ) {
        this(
            id,
            uploaderId,
            idempotencyKey,
            fileName,
            contentType,
            sizeBytes,
            createdAt,
            expiresAt,
            leaseToken,
            leaseUntil,
            completedAt,
            rejection,
            objectKey,
            cleanupStarted,
            MediaUsage.POST_ATTACHMENT
        );
    }
}

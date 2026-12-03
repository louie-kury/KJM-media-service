package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.model.DirectUploadSession;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface DirectUploadSessionPort {
    boolean insert(DirectUploadSession session);

    Optional<DirectUploadSession> findByRequest(UUID uploaderId, String idempotencyKey);

    Optional<DirectUploadSession> findById(UUID uploadId);

    boolean claim(UUID uploadId, UUID token, Instant now, Instant until);

    boolean claimRecovery(UUID uploadId, UUID token, Instant now, Instant until, Instant minimumExpiry);

    boolean refresh(UUID uploadId, UUID token, Instant now, Instant until);

    void release(UUID uploadId, UUID token);

    boolean finish(UUID uploadId, UUID token, Instant completedAt);

    void reject(UUID uploadId, UUID token, ErrorCode reason);
}

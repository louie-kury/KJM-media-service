package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.upload.application.model.PhotoCleanupCandidate;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface PhotoCleanupTransactions {
    List<PhotoCleanupCandidate> findDue(Instant now);

    boolean claim(long mediaId, Instant runStartedAt, Instant now, UUID claimToken);

    void markDeleted(long mediaId, UUID claimToken, Instant deletedAt);
}

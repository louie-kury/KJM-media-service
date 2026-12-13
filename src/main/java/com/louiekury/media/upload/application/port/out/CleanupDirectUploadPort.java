package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.application.model.DirectUploadCleanupClaim;
import com.louiekury.media.upload.application.model.DirectUploadCleanupQueue;
import java.time.Instant;
import java.util.Optional;

public interface CleanupDirectUploadPort {
    void recoverExpiredClaims(Instant now, int limit);

    Optional<DirectUploadCleanupClaim> claimNext(
        DirectUploadCleanupQueue queue,
        Instant now,
        Instant expiredBefore,
        Instant leaseUntil
    );

    boolean mayDelete(DirectUploadCleanupClaim claim, Instant now);

    void scheduleRecheck(DirectUploadCleanupClaim claim, Instant now, Instant nextAt);

    void recordFailure(DirectUploadCleanupClaim claim, Instant now);
}

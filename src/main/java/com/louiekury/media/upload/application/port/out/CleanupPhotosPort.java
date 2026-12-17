package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.application.model.PhotoCleanupCandidate;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface CleanupPhotosPort {
    List<PhotoCleanupCandidate> findDue(Instant cutoff, Instant now);

    boolean claim(long mediaId, Instant cutoff, Instant now, Instant claimUntil, UUID claimToken);

    void markDeleted(long mediaId, UUID claimToken, Instant deletedAt);
}

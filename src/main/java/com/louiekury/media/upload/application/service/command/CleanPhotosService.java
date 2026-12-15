package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.upload.application.model.PhotoCleanupCandidate;
import com.louiekury.media.upload.application.port.in.command.CleanPhotosUseCase;
import com.louiekury.media.upload.application.port.out.DeletePhotoObjectPort;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class CleanPhotosService implements CleanPhotosUseCase {
    private static final Logger LOG = LoggerFactory.getLogger(CleanPhotosService.class);

    private final PhotoCleanupTransactions photos;
    private final DeletePhotoObjectPort objects;
    private final Clock clock;

    public CleanPhotosService(PhotoCleanupTransactions photos, DeletePhotoObjectPort objects, Clock clock) {
        this.photos = photos;
        this.objects = objects;
        this.clock = clock;
    }

    @Override
    public void clean() {
        Instant runStartedAt = clock.instant();
        for (PhotoCleanupCandidate candidate : photos.findDue(runStartedAt)) {
            clean(candidate, runStartedAt);
        }
    }

    private void clean(PhotoCleanupCandidate candidate, Instant runStartedAt) {
        long mediaId = candidate.getMediaId();
        Instant now = clock.instant();
        UUID claimToken = UUID.randomUUID();
        try {
            if (photos.claim(mediaId, runStartedAt, now, claimToken)) {
                // The claim is durable before storage is called. A failure leaves it retryable after the lease.
                objects.deleteIfPresent(candidate.getObjectKey());
                photos.markDeleted(mediaId, claimToken, clock.instant());
            }
        } catch (RuntimeException exception) {
            LOG.warn("Photo cleanup will retry for media row {}", mediaId, exception);
        }
    }
}

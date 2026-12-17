package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.upload.application.model.PhotoCleanupCandidate;
import com.louiekury.media.upload.application.port.out.CleanupPhotosPort;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PhotoCleanupTransactionService implements PhotoCleanupTransactions {
    private static final Duration RETENTION = Duration.ofHours(24);
    private static final Duration CLAIM_LEASE = Duration.ofMinutes(5);

    private final CleanupPhotosPort photos;

    public PhotoCleanupTransactionService(CleanupPhotosPort photos) {
        this.photos = photos;
    }

    @Override
    @Transactional(readOnly = true)
    public List<PhotoCleanupCandidate> findDue(Instant now) {
        return photos.findDue(now.minus(RETENTION), now);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean claim(long mediaId, Instant runStartedAt, Instant now, UUID claimToken) {
        return photos.claim(mediaId, runStartedAt.minus(RETENTION), now, now.plus(CLAIM_LEASE), claimToken);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markDeleted(long mediaId, UUID claimToken, Instant deletedAt) {
        photos.markDeleted(mediaId, claimToken, deletedAt);
    }
}

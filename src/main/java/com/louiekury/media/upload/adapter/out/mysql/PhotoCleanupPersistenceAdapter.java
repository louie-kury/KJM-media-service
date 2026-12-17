package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.upload.adapter.out.mysql.repository.PhotoCleanupJpaRepository;
import com.louiekury.media.upload.application.model.PhotoCleanupCandidate;
import com.louiekury.media.upload.application.port.out.CleanupPhotosPort;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class PhotoCleanupPersistenceAdapter implements CleanupPhotosPort {
    private final PhotoCleanupJpaRepository repository;

    public PhotoCleanupPersistenceAdapter(PhotoCleanupJpaRepository repository) {
        this.repository = repository;
    }

    @Override
    public List<PhotoCleanupCandidate> findDue(Instant cutoff, Instant now) {
        return repository
            .findDueAbandonedPhotos(utc(cutoff), utc(now))
            .stream()
            .map(row -> new PhotoCleanupCandidate(row.getMediaId(), row.getObjectKey()))
            .toList();
    }

    @Override
    public boolean claim(long mediaId, Instant cutoff, Instant now, Instant claimUntil, UUID claimToken) {
        if (repository.lockCleanupMedia(mediaId) == null || repository
            .claimAbandonedPhoto(mediaId, utc(cutoff), utc(now), utc(claimUntil), claimToken.toString()) != 1) {
            return false;
        }
        // Finalize the exact claimed connection before releasing the row lock for S3.
        if (repository.abandonClaimedMemberPhoto(mediaId, utc(now)) == 1
            && repository.detachClaimedMemberPhoto(mediaId) != 1) {
            throw new IllegalStateException("Claimed member attachment has changed");
        }
        return true;
    }

    @Override
    public void markDeleted(long mediaId, UUID claimToken, Instant deletedAt) {
        repository.markClaimedPhotoDeleted(mediaId, claimToken.toString(), utc(deletedAt));
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
    }
}

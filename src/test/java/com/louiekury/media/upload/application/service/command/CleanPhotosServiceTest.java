package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.upload.application.model.PhotoCleanupCandidate;
import com.louiekury.media.upload.application.port.out.CleanupPhotosPort;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CleanPhotosServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-15T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void onlyDeletesClaimedCandidatesAndMarksThemAfterStorage() {
        List<String> calls = new ArrayList<>();
        PhotoCleanupTransactions photos = new PhotoCleanupTransactionService(new TestPhotos(calls));

        new CleanPhotosService(photos, key -> calls.add("delete:" + key), CLOCK).clean();

        assertEquals(List.of("claim:1", "claim:2", "delete:photo-2", "complete:2"), calls);
    }

    @Test
    void storageFailureLeavesCandidateForRetry() {
        List<String> calls = new ArrayList<>();
        PhotoCleanupTransactions photos = new PhotoCleanupTransactionService(new TestPhotos(calls));

        new CleanPhotosService(photos, key -> {
            throw new IllegalStateException("storage unavailable");
        }, CLOCK).clean();

        assertEquals(List.of("claim:1", "claim:2"), calls);
    }

    private static class TestPhotos implements CleanupPhotosPort {
        private final List<String> calls;
        private UUID token;

        TestPhotos(List<String> calls) {
            this.calls = calls;
        }

        @Override
        public List<PhotoCleanupCandidate> findDue(Instant cutoff, Instant now) {
            assertEquals(NOW.minusSeconds(86400), cutoff);
            assertEquals(NOW, now);
            return List.of(new PhotoCleanupCandidate(1, "photo-1"), new PhotoCleanupCandidate(2, "photo-2"));
        }

        @Override
        public boolean claim(long mediaId, Instant cutoff, Instant now, Instant claimUntil, UUID claimToken) {
            assertEquals(NOW.minusSeconds(86400), cutoff);
            assertEquals(NOW.plusSeconds(300), claimUntil);
            token = claimToken;
            calls.add("claim:" + mediaId);
            return mediaId == 2;
        }

        @Override
        public void markDeleted(long mediaId, UUID claimToken, Instant deletedAt) {
            assertEquals(token, claimToken);
            assertEquals(NOW, deletedAt);
            calls.add("complete:" + mediaId);
        }
    }
}

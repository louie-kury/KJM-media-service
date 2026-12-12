package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.upload.application.model.DirectUploadCleanupClaim;
import com.louiekury.media.upload.application.model.DirectUploadCleanupQueue;
import com.louiekury.media.upload.application.port.in.command.CleanDirectUploadsUseCase;
import com.louiekury.media.upload.application.port.out.CleanupDirectUploadPort;
import com.louiekury.media.upload.application.port.out.DeleteDirectUploadObjectPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class CleanDirectUploadsService implements CleanDirectUploadsUseCase {
    private static final Logger LOG = LoggerFactory.getLogger(CleanDirectUploadsService.class);

    private final CleanupDirectUploadPort sessions;
    private final DeleteDirectUploadObjectPort objects;
    private final Clock clock;
    private final Duration transferGrace;
    private final Duration recheckDelay;
    private final Duration claimLease;
    private final int batchSize;
    private final int recheckBatchSize;

    public CleanDirectUploadsService(
        CleanupDirectUploadPort sessions,
        DeleteDirectUploadObjectPort objects,
        Clock clock,
        Duration transferGrace,
        Duration recheckDelay,
        Duration claimLease,
        int batchSize,
        int recheckBatchSize
    ) {
        this.sessions = Objects.requireNonNull(sessions);
        this.objects = Objects.requireNonNull(objects);
        this.clock = Objects.requireNonNull(clock);
        this.transferGrace = positive(transferGrace);
        this.recheckDelay = positive(recheckDelay);
        this.claimLease = positive(claimLease);
        this.batchSize = validateBatchSize(batchSize);
        this.recheckBatchSize = validateBatchSize(recheckBatchSize);
    }

    @Override
    public void cleanDirectUploads() {
        sessions.recoverExpiredClaims(clock.instant(), batchSize);
        cleanDue(DirectUploadCleanupQueue.RETRY, batchSize);
        cleanDue(DirectUploadCleanupQueue.NEW, batchSize);
        cleanDue(DirectUploadCleanupQueue.RECHECK, recheckBatchSize);
    }

    private void cleanDue(DirectUploadCleanupQueue queue, int limit) {
        for (int i = 0; i < limit; i++) {
            Instant now = clock.instant();
            Instant until = now.plus(claimLease);
            var candidate = sessions.claimNext(queue, now, now.minus(transferGrace), until);
            if (candidate.isEmpty()) {
                return;
            }
            DirectUploadCleanupClaim claim = candidate.orElseThrow();
            if (mayDelete(claim, clock.instant()) && clock.instant().isBefore(until)) {
                clean(claim);
            }
        }
    }

    private boolean mayDelete(DirectUploadCleanupClaim claim, Instant now) {
        try {
            return sessions.mayDelete(claim, now);
        } catch (RuntimeException failure) {
            LOG
                .error(
                    "직접 업로드 파일 삭제 전 DB 확인에 실패했습니다. uploadId={}, attempt={}, failureType={}",
                    claim.getUploadId(),
                    claim.getFailures() + 1,
                    failure.getClass().getSimpleName()
                );
            throw failure;
        }
    }

    private void clean(DirectUploadCleanupClaim claim) {
        try {
            objects.deleteIfPresent(claim.getObjectKey());
        } catch (RuntimeException failure) {
            LOG
                .error(
                    "직접 업로드 파일 정리에 실패했습니다. uploadId={}, attempt={}, failureType={}",
                    claim.getUploadId(),
                    claim.getFailures() + 1,
                    failure.getClass().getSimpleName()
                );
            sessions.recordFailure(claim, clock.instant());
            return;
        }
        Instant now = clock.instant();
        sessions.scheduleRecheck(claim, now, now.plus(recheckDelay));
    }

    private static int validateBatchSize(int size) {
        if (size < 1 || size > 1000) {
            throw new IllegalArgumentException("cleanup batch size must be between 1 and 1000");
        }
        return size;
    }

    private static Duration positive(Duration duration) {
        if (duration.compareTo(Duration.ofMillis(1)) < 0) {
            throw new IllegalArgumentException("cleanup duration must be at least 1ms");
        }
        return duration;
    }
}

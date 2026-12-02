package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.upload.application.UploadJobValidator;
import com.louiekury.media.upload.application.model.UploadJobCursor;
import com.louiekury.media.upload.application.model.UploadRecoveryCheckpoint;
import com.louiekury.media.upload.application.port.in.command.RecheckUploadJobsUseCase;
import com.louiekury.media.upload.application.port.in.dto.GetPreparedUploadJobsRequestDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverUploadJobResultDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverUploadJobResultDto.Status;
import com.louiekury.media.upload.application.port.out.RecordUploadRecoveryObservationPort;
import com.louiekury.media.upload.application.port.out.UploadRecoveryCheckpointPort;
import com.louiekury.media.upload.application.recoveruploadjob.RecoverUploadJobUseCase;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class RecheckUploadJobsService implements RecheckUploadJobsUseCase {
    private static final Logger LOG = LoggerFactory.getLogger(RecheckUploadJobsService.class);

    private final RecoverUploadJobUseCase recovery;
    private final UploadRecoveryCheckpointPort checkpoints;
    private final RecordUploadRecoveryObservationPort observations;
    private final Clock clock;
    private final Duration gracePeriod;
    private final int pageSize;

    public RecheckUploadJobsService(
        RecoverUploadJobUseCase recovery,
        UploadRecoveryCheckpointPort checkpoints,
        RecordUploadRecoveryObservationPort observations,
        Clock clock,
        Duration gracePeriod,
        int pageSize
    ) {
        this.recovery = Objects.requireNonNull(recovery);
        this.checkpoints = Objects.requireNonNull(checkpoints);
        this.observations = Objects.requireNonNull(observations);
        this.clock = Objects.requireNonNull(clock);
        this.gracePeriod = Objects.requireNonNull(gracePeriod);
        if (gracePeriod.isNegative()) {
            throw new IllegalArgumentException("Upload recovery grace-period must be nonnegative");
        }
        if (pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("Upload recovery page-size must be between 1 and 100");
        }
        try {
            UploadJobValidator.validateTime(calculateCutoff());
        } catch (ArithmeticException | DateTimeException | BusinessException failure) {
            throw new IllegalArgumentException(
                "media.upload-recovery.grace-period produces a cutoff outside the MySQL DATETIME range",
                failure
            );
        }
        this.pageSize = pageSize;
    }

    @Override
    public void recheckUploadJobs() {
        UploadRecoveryCheckpoint checkpoint = loadOrStartSweep();
        if (checkpoint == null) {
            return;
        }
        try {
            var query = GetPreparedUploadJobsRequestDto.of(checkpoint.getCutoff(), pageSize, checkpoint.getCursor());
            // 먼저 시작한 검사가 늦게 끝나도 더 최근 결과를 덮지 않도록 시작 시각을 남긴다.
            Instant observedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
            var page = recovery.recoverPreparedUploadJobs(query);
            var results = page.getResults();
            var nextCursor = page.getNextCursor();
            if (results.isEmpty() != (nextCursor == null)) {
                throw new IllegalStateException("Recovery page and cursor are inconsistent");
            }
            var counts = new EnumMap<Status, Integer>(Status.class);
            for (var result : results) {
                counts.merge(result.getStatus(), 1, Integer::sum);
                recordObservation(result, observedAt);
            }
            boolean saved = saveCheckpoint(checkpoint, results.isEmpty() ? null : checkpoint.getCutoff(), nextCursor);
            LOG
                .info(
                    "업로드 재검사 페이지를 처리했습니다. version={}, count={}, statuses={}, checkpointSaved={}",
                    checkpoint.getVersion(),
                    results.size(),
                    counts,
                    saved
                );
        } catch (RuntimeException failure) {
            LOG
                .error(
                    "업로드 재검사 페이지 처리에 실패했습니다. version={}, failureType={}",
                    checkpoint.getVersion(),
                    failure.getClass().getSimpleName()
                );
        }
    }

    private void recordObservation(RecoverUploadJobResultDto result, Instant observedAt) {
        Status status = result.getStatus();
        // 확정 저장 거절은 운영 조회에서 기존 storage_rejected 값으로 표시한다.
        if (status == Status.COMPLETED || status == Status.JOB_NOT_FOUND || status == Status.STORAGE_REJECTED) {
            return;
        }
        try {
            observations.record(result.getJobId(), status, observedAt);
        } catch (RuntimeException failure) {
            LOG
                .warn(
                    "업로드 재검사 결과 저장에 실패했습니다. jobId={}, failureType={}",
                    result.getJobId(),
                    failure.getClass().getSimpleName()
                );
        }
    }

    private UploadRecoveryCheckpoint loadOrStartSweep() {
        UploadRecoveryCheckpoint checkpoint;
        try {
            checkpoint = checkpoints.load();
        } catch (RuntimeException failure) {
            LOG.error("업로드 재검사 위치 조회에 실패했습니다. failureType={}", failure.getClass().getSimpleName());
            return null;
        }
        if (checkpoint.getCutoff() != null) {
            return checkpoint;
        }
        Instant cutoff = calculateCutoff();
        var started = new UploadRecoveryCheckpoint(checkpoint.getVersion() + 1, cutoff, null);
        return saveCheckpoint(checkpoint, cutoff, null) ? started : null;
    }

    private Instant calculateCutoff() {
        return clock.instant().minus(gracePeriod).truncatedTo(ChronoUnit.MICROS);
    }

    private boolean saveCheckpoint(UploadRecoveryCheckpoint expected, Instant cutoff, UploadJobCursor cursor) {
        try {
            if (checkpoints.save(expected, cutoff, cursor)) {
                return true;
            }
            LOG.debug("업로드 재검사 위치가 이미 변경되었습니다. version={}", expected.getVersion());
        } catch (RuntimeException failure) {
            LOG
                .error(
                    "업로드 재검사 위치 저장에 실패했습니다. version={}, failureType={}",
                    expected.getVersion(),
                    failure.getClass().getSimpleName()
                );
        }
        return false;
    }
}

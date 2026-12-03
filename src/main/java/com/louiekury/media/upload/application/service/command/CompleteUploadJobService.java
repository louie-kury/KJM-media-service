package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.UploadJobValidator;
import com.louiekury.media.upload.application.port.in.command.CompleteUploadJobUseCase;
import com.louiekury.media.upload.application.port.out.CompleteUploadJobPort;
import com.louiekury.media.upload.application.port.out.GetUploadJobPort;
import com.louiekury.media.upload.domain.UploadJob;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class CompleteUploadJobService implements CompleteUploadJobUseCase {
    @NonNull
    private final CompleteUploadJobPort completion;
    @NonNull
    private final GetUploadJobPort jobs;
    @NonNull
    private final Clock clock;

    @Override
    public Optional<Instant> completeUploadJob(UploadJob job) {
        UploadJobValidator.validate(job);
        if (job.isCompleted() || job.getChecksumSha256() == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "expected prepared upload with checksum");
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Instant completedAt = now.isBefore(job.getUpdatedAt()) ? job.getUpdatedAt() : now;
        UploadJobValidator.validateTime(completedAt);
        try {
            if (completion.completeUploadJob(job, completedAt)) {
                return Optional.of(completedAt);
            }
        } catch (BusinessException error) {
            if (error.getErrorCode() == ErrorCode.UPLOAD_JOB_COMMIT_OUTCOME_UNKNOWN) {
                Optional<Instant> confirmed = confirmUnknownCommit(job, error);
                if (confirmed.isPresent()) {
                    return confirmed;
                }
            }
            throw error;
        }
        return findCompleted(job);
    }

    private Optional<Instant> confirmUnknownCommit(UploadJob job, BusinessException error) {
        try {
            return findCompleted(job);
        } catch (RuntimeException readFailure) {
            if (readFailure != error) {
                error.addSuppressed(readFailure);
            }
            return Optional.empty();
        }
    }

    private Optional<Instant> findCompleted(UploadJob expected) {
        return jobs
            .getUploadJob(expected.getJobId())
            .filter(UploadJob::isCompleted)
            .filter(expected::hasSamePreparation)
            .map(UploadJob::getUpdatedAt);
    }
}

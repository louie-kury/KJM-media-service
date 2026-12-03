package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.storage.application.getmediaobjectmetadata.GetMediaObjectMetadataUseCase;
import com.louiekury.media.storage.application.model.ObservedObject;
import com.louiekury.media.upload.application.model.UploadJobCursor;
import com.louiekury.media.upload.application.port.in.command.CompleteUploadJobUseCase;
import com.louiekury.media.upload.application.port.in.command.RecoverUploadJobUseCase;
import com.louiekury.media.upload.application.port.in.dto.GetPreparedUploadJobsRequestDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverPreparedUploadJobsResultDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverPreparedUploadJobsResultDto.JobResultDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverUploadJobResultDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverUploadJobResultDto.Status;
import com.louiekury.media.upload.application.port.out.GetUploadJobPort;
import com.louiekury.media.upload.domain.UploadJob;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class RecoverUploadJobService implements RecoverUploadJobUseCase {
    private final GetUploadJobPort jobs;
    private final GetMediaObjectMetadataUseCase metadata;
    private final CompleteUploadJobUseCase completion;
    private final Clock clock;

    public RecoverUploadJobService(
        GetUploadJobPort jobs,
        GetMediaObjectMetadataUseCase metadata,
        CompleteUploadJobUseCase completion,
        Clock clock
    ) {
        this.jobs = Objects.requireNonNull(jobs);
        this.metadata = Objects.requireNonNull(metadata);
        this.completion = Objects.requireNonNull(completion);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public RecoverUploadJobResultDto recoverUploadJob(UUID jobId) {
        if (jobId == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_QUERY, "jobId is required");
        }
        return jobs
            .getUploadJob(jobId)
            .map(this::recover)
            .orElseGet(() -> RecoverUploadJobResultDto.pending(jobId, Status.JOB_NOT_FOUND));
    }

    @Override
    public RecoverPreparedUploadJobsResultDto recoverPreparedUploadJobs(GetPreparedUploadJobsRequestDto query) {
        if (query == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_QUERY, "query is required");
        }
        List<UploadJob> candidates = jobs.getPreparedUploadJobs(query);
        if (candidates.isEmpty()) {
            return new RecoverPreparedUploadJobsResultDto(List.of(), null);
        }
        UploadJob last = candidates.get(candidates.size() - 1);
        UploadJobCursor next = UploadJobCursor.of(last.getUpdatedAt(), last.getJobId());
        return new RecoverPreparedUploadJobsResultDto(candidates.stream().map(this::recoverCandidate).toList(), next);
    }

    private JobResultDto recoverCandidate(UploadJob job) {
        // 앞선 후보가 오래 걸려도 이 작업의 실제 검사 시작 시각을 기록한다.
        Instant startedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return new JobResultDto(recover(job), startedAt);
    }

    private RecoverUploadJobResultDto recover(UploadJob job) {
        UUID jobId = job.getJobId();
        if (job.isCompleted()) {
            return RecoverUploadJobResultDto.completed(jobId, job.getUpdatedAt());
        }
        if (job.isStorageRejected()) {
            return RecoverUploadJobResultDto.pending(jobId, Status.STORAGE_REJECTED);
        }
        if (job.getChecksumSha256() == null || job.getContentType() == null || job.getFileSizeBytes() == null) {
            return RecoverUploadJobResultDto.pending(jobId, Status.MISSING_EXPECTED_METADATA);
        }

        Optional<ObservedObject> observed;
        try {
            observed = metadata.getMediaObjectMetadata(job.getObjectKey());
        } catch (RuntimeException failure) {
            return RecoverUploadJobResultDto.observationFailed(jobId, failure);
        }
        if (observed.isEmpty()) {
            return RecoverUploadJobResultDto.pending(jobId, Status.OBJECT_ABSENT);
        }
        ObservedObject object = observed.get();
        if (object.getContentType() == null || object.getContentType().isBlank()
            || !"FULL_OBJECT".equals(object.getChecksumType()) || object.getChecksumSha256() == null
            || object.getChecksumSha256().isBlank()) {
            return RecoverUploadJobResultDto.pending(jobId, Status.MISSING_OBJECT_METADATA);
        }
        if (!job.getObjectKey().equals(object.getKey()) || job.getFileSizeBytes() != object.getSizeBytes()
            || !job.getContentType().equals(object.getContentType())
            || !job.getChecksumSha256().equals(object.getChecksumSha256())) {
            return RecoverUploadJobResultDto.pending(jobId, Status.METADATA_MISMATCH);
        }
        try {
            return completion
                .completeUploadJob(job)
                .map(completedAt -> RecoverUploadJobResultDto.completed(jobId, completedAt))
                .orElseGet(() -> RecoverUploadJobResultDto.pending(jobId, Status.COMPLETION_CONFLICT));
        } catch (RuntimeException failure) {
            return RecoverUploadJobResultDto.completionFailed(jobId, failure);
        }
    }
}

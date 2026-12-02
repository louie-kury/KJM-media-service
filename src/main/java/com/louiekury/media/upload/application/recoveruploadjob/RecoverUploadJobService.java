package com.louiekury.media.upload.application.recoveruploadjob;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.storage.application.getmediaobjectmetadata.GetMediaObjectMetadataUseCase;
import com.louiekury.media.storage.application.model.ObservedObject;
import com.louiekury.media.upload.application.completeuploadjob.CompleteUploadJobUseCase;
import com.louiekury.media.upload.application.model.GetPreparedUploadJobsQuery;
import com.louiekury.media.upload.application.model.UploadJobCursor;
import com.louiekury.media.upload.application.port.out.GetUploadJobPort;
import com.louiekury.media.upload.application.recoveruploadjob.RecoverUploadJobResult.Status;
import com.louiekury.media.upload.domain.UploadJob;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@RequiredArgsConstructor
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class RecoverUploadJobService implements RecoverUploadJobUseCase {
    @NonNull
    private final GetUploadJobPort jobs;
    @NonNull
    private final GetMediaObjectMetadataUseCase metadata;
    @NonNull
    private final CompleteUploadJobUseCase completion;

    @Override
    public RecoverUploadJobResult recoverUploadJob(UUID jobId) {
        if (jobId == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_QUERY, "jobId is required");
        }
        return jobs
            .getUploadJob(jobId)
            .map(this::recover)
            .orElseGet(() -> RecoverUploadJobResult.pending(jobId, Status.JOB_NOT_FOUND));
    }

    @Override
    public RecoverPreparedUploadJobsResult recoverPreparedUploadJobs(GetPreparedUploadJobsQuery query) {
        if (query == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_QUERY, "query is required");
        }
        List<UploadJob> candidates = jobs.getPreparedUploadJobs(query);
        if (candidates.isEmpty()) {
            return new RecoverPreparedUploadJobsResult(List.of(), null);
        }
        UploadJob last = candidates.get(candidates.size() - 1);
        UploadJobCursor next = UploadJobCursor.of(last.getUpdatedAt(), last.getJobId());
        return new RecoverPreparedUploadJobsResult(candidates.stream().map(this::recover).toList(), next);
    }

    private RecoverUploadJobResult recover(UploadJob job) {
        UUID jobId = job.getJobId();
        if (job.isCompleted()) {
            return RecoverUploadJobResult.completed(jobId, job.getUpdatedAt());
        }
        if (job.isStorageRejected()) {
            return RecoverUploadJobResult.pending(jobId, Status.STORAGE_REJECTED);
        }
        if (job.getChecksumSha256() == null || job.getContentType() == null || job.getFileSizeBytes() == null) {
            return RecoverUploadJobResult.pending(jobId, Status.MISSING_EXPECTED_METADATA);
        }

        Optional<ObservedObject> observed;
        try {
            observed = metadata.getMediaObjectMetadata(job.getObjectKey());
        } catch (RuntimeException failure) {
            return new RecoverUploadJobResult(jobId, Status.OBSERVATION_FAILED, null, failure);
        }
        if (observed.isEmpty()) {
            return RecoverUploadJobResult.pending(jobId, Status.OBJECT_ABSENT);
        }
        ObservedObject object = observed.get();
        if (object.getContentType() == null || object.getContentType().isBlank()
            || !"FULL_OBJECT".equals(object.getChecksumType()) || object.getChecksumSha256() == null
            || object.getChecksumSha256().isBlank()) {
            return RecoverUploadJobResult.pending(jobId, Status.MISSING_OBJECT_METADATA);
        }
        if (!job.getObjectKey().equals(object.getKey()) || job.getFileSizeBytes() != object.getSizeBytes()
            || !job.getContentType().equals(object.getContentType())
            || !job.getChecksumSha256().equals(object.getChecksumSha256())) {
            return RecoverUploadJobResult.pending(jobId, Status.METADATA_MISMATCH);
        }
        try {
            return completion
                .completeUploadJob(job)
                .map(completedAt -> RecoverUploadJobResult.completed(jobId, completedAt))
                .orElseGet(() -> RecoverUploadJobResult.pending(jobId, Status.COMPLETION_CONFLICT));
        } catch (RuntimeException failure) {
            return new RecoverUploadJobResult(jobId, Status.COMPLETION_FAILED, null, failure);
        }
    }
}

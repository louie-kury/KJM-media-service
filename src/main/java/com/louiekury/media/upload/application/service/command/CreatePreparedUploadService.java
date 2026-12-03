package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageUseCase;
import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageRequestDto;
import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageResultDto;
import com.louiekury.media.upload.application.PreparedUploadException;
import com.louiekury.media.upload.application.UploadJobValidator;
import com.louiekury.media.upload.application.port.in.command.CompleteUploadJobUseCase;
import com.louiekury.media.upload.application.port.in.command.CreatePreparedUploadUseCase;
import com.louiekury.media.upload.application.port.in.command.CreateUploadJobUseCase;
import com.louiekury.media.upload.application.port.in.dto.CreatePreparedUploadRequestDto;
import com.louiekury.media.upload.application.port.in.dto.CreatePreparedUploadResultDto;
import com.louiekury.media.upload.application.port.in.dto.CreateUploadJobRequestDto;
import com.louiekury.media.upload.application.port.out.UploadRequestPort;
import com.louiekury.media.upload.domain.UploadJob;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class CreatePreparedUploadService implements CreatePreparedUploadUseCase {
    private final CreateMediaStorageUseCase storage;
    private final CreateUploadJobUseCase jobs;
    private final CompleteUploadJobUseCase completion;
    private final UploadRequestPort requests;
    private final String keyPrefix;
    private final Clock clock;

    public CreatePreparedUploadService(
        CreateMediaStorageUseCase storage,
        CreateUploadJobUseCase jobs,
        CompleteUploadJobUseCase completion,
        String keyPrefix,
        Clock clock
    ) {
        this(storage, jobs, completion, keyPrefix, clock, null);
    }

    public CreatePreparedUploadService(
        CreateMediaStorageUseCase storage,
        CreateUploadJobUseCase jobs,
        CompleteUploadJobUseCase completion,
        String keyPrefix,
        Clock clock,
        UploadRequestPort requests
    ) {
        this.storage = Objects.requireNonNull(storage);
        this.jobs = Objects.requireNonNull(jobs);
        this.completion = Objects.requireNonNull(completion);
        this.clock = Objects.requireNonNull(clock);
        this.requests = requests;
        this.keyPrefix = keyPrefix.isEmpty() ? "" : keyPrefix.replaceFirst("/+\\z", "") + "/";
        try {
            UploadJobValidator.validateObjectKey(this.keyPrefix + "00000000-0000-0000-0000-000000000000");
        } catch (BusinessException invalidPrefix) {
            throw new IllegalArgumentException("invalid storage key prefix", invalidPrefix);
        }
    }

    @Override
    public CreatePreparedUploadResultDto createPreparedUpload(CreatePreparedUploadRequestDto command) {
        if (command == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "command is required");
        }
        if (command.getUploaderId() == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "uploaderId is required");
        }
        if (command.getFileName() != null && !command.getFileName().isBlank()) {
            UploadJobValidator.validateFileName(command.getFileName());
        }
        if (command.getIdempotencyKey() != null && requests == null) {
            throw new IllegalStateException("Upload requests are not configured");
        }
        String key = keyPrefix + UUID.randomUUID();
        var attempt = new PreparationAttempt();
        try {
            CreateMediaStorageRequestDto storageCommand = CreateMediaStorageRequestDto
                .of(command.getUsage(), command.getFileName(), command.getContentType(), command.getInput(), key);
            CreateMediaStorageResultDto stored = storage.createMediaStorage(storageCommand, validated -> {
                Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
                UUID jobId = UUID.randomUUID();
                String contentType = validated.getType().getMimeType();
                if (validated.getChecksumSha256() == null) {
                    throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "checksumSha256 is required");
                }
                attempt
                    .record(
                        new UploadJob(
                            jobId,
                            key,
                            command.getUploaderId(),
                            command.getUsage(),
                            now,
                            now,
                            command.getFileName(),
                            contentType,
                            validated.getSizeBytes(),
                            validated.getChecksumSha256(),
                            UploadJob.PREPARED,
                            command.getIdempotencyKey(),
                            false
                        )
                    );
            });
            Instant completedAt = completion
                .completeUploadJob(attempt.job)
                .orElseThrow(() -> new BusinessException(ErrorCode.UPLOAD_JOB_COMPLETION_CONFLICT));
            return CreatePreparedUploadResultDto.of(attempt.job.getJobId(), stored, completedAt);
        } catch (RuntimeException failure) {
            if (attempt.job == null) {
                throw failure;
            }
            throw prepareFailure(attempt.job, failure);
        }
    }

    private PreparedUploadException prepareFailure(UploadJob proposed, RuntimeException failure) {
        if (proposed.getIdempotencyKey() == null || !(failure instanceof BusinessException business)
            || (business.getErrorCode() != ErrorCode.UPLOAD_REQUEST_KEY_EXISTS
                && business.getErrorCode() != ErrorCode.UPLOAD_JOB_COMMIT_OUTCOME_UNKNOWN)) {
            return new PreparedUploadException(proposed.getJobId(), failure);
        }
        UploadJob existing = requests
            .findUploadJobByRequest(proposed.getUploaderId(), proposed.getIdempotencyKey())
            .orElseThrow(() -> new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, failure));
        if (!proposed.hasSameContent(existing)) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_CONFLICT);
        }
        return new PreparedUploadException(existing.getJobId(), failure);
    }

    private final class PreparationAttempt {
        private UploadJob job;

        private void record(UploadJob prepared) {
            UploadJobValidator.validate(prepared);
            job = prepared;
            jobs
                .createUploadJob(
                    CreateUploadJobRequestDto
                        .of(
                            prepared.getJobId(),
                            prepared.getObjectKey(),
                            prepared.getUploaderId(),
                            prepared.getUsage(),
                            prepared.getCreatedAt(),
                            prepared.getUpdatedAt(),
                            prepared.getFileName(),
                            prepared.getContentType(),
                            prepared.getFileSizeBytes(),
                            prepared.getChecksumSha256(),
                            prepared.getIdempotencyKey()
                        )
                );
        }
    }
}

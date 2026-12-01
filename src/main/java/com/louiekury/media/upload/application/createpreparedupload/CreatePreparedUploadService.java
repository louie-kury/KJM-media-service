package com.louiekury.media.upload.application.createpreparedupload;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageCommand;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageResult;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageUseCase;
import com.louiekury.media.upload.application.PreparedUploadException;
import com.louiekury.media.upload.application.UploadJobValidator;
import com.louiekury.media.upload.application.completeuploadjob.CompleteUploadJobUseCase;
import com.louiekury.media.upload.application.createuploadjob.CreateUploadJobCommand;
import com.louiekury.media.upload.application.createuploadjob.CreateUploadJobUseCase;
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
    private final String keyPrefix;
    private final Clock clock;

    public CreatePreparedUploadService(
        CreateMediaStorageUseCase storage,
        CreateUploadJobUseCase jobs,
        CompleteUploadJobUseCase completion,
        String keyPrefix,
        Clock clock
    ) {
        this.storage = Objects.requireNonNull(storage);
        this.jobs = Objects.requireNonNull(jobs);
        this.completion = Objects.requireNonNull(completion);
        this.clock = Objects.requireNonNull(clock);
        this.keyPrefix = keyPrefix.isEmpty() ? "" : keyPrefix.replaceFirst("/+\\z", "") + "/";
        try {
            UploadJobValidator.validateObjectKey(this.keyPrefix + "00000000-0000-0000-0000-000000000000");
        } catch (BusinessException invalidPrefix) {
            throw new IllegalArgumentException("invalid storage key prefix", invalidPrefix);
        }
    }

    @Override
    public CreatePreparedUploadResult createPreparedUpload(CreatePreparedUploadCommand command) {
        if (command == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "command is required");
        }
        if (command.getUploaderId() == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "uploaderId is required");
        }
        if (command.getFileName() != null && !command.getFileName().isBlank()) {
            UploadJobValidator.validateFileName(command.getFileName());
        }
        String key = keyPrefix + UUID.randomUUID();
        var attempt = new PreparationAttempt();
        try {
            CreateMediaStorageCommand storageCommand = CreateMediaStorageCommand
                .of(command.getUsage(), command.getFileName(), command.getContentType(), command.getInput(), key);
            CreateMediaStorageResult stored = storage.createMediaStorage(storageCommand, validated -> {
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
                            validated.getChecksumSha256()
                        )
                    );
            });
            Instant completedAt = completion
                .completeUploadJob(attempt.job)
                .orElseThrow(() -> new BusinessException(ErrorCode.UPLOAD_JOB_COMPLETION_CONFLICT));
            return CreatePreparedUploadResult.of(attempt.job.getJobId(), stored, completedAt);
        } catch (RuntimeException failure) {
            if (attempt.job == null) {
                throw failure;
            }
            throw new PreparedUploadException(attempt.job.getJobId(), failure);
        }
    }

    private final class PreparationAttempt {
        private UploadJob job;

        private void record(UploadJob prepared) {
            UploadJobValidator.validate(prepared);
            job = prepared;
            jobs
                .createUploadJob(
                    CreateUploadJobCommand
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
                            prepared.getChecksumSha256()
                        )
                );
        }
    }
}

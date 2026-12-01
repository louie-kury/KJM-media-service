package com.louiekury.media.upload.application.createpreparedupload;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageCommand;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageResult;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageUseCase;
import com.louiekury.media.upload.application.PreparedUploadException;
import com.louiekury.media.upload.application.UploadJobValidator;
import com.louiekury.media.upload.application.createuploadjob.CreateUploadJobCommand;
import com.louiekury.media.upload.application.createuploadjob.CreateUploadJobUseCase;
import com.louiekury.media.upload.domain.UploadJob;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

public class CreatePreparedUploadService implements CreatePreparedUploadUseCase {
    private final CreateMediaStorageUseCase storage;
    private final CreateUploadJobUseCase jobs;
    private final String keyPrefix;
    private final Clock clock;

    public CreatePreparedUploadService(
        CreateMediaStorageUseCase storage,
        CreateUploadJobUseCase jobs,
        String keyPrefix,
        Clock clock
    ) {
        this.storage = Objects.requireNonNull(storage);
        this.jobs = Objects.requireNonNull(jobs);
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
                UploadJobValidator
                    .validate(
                        new UploadJob(
                            jobId,
                            key,
                            command.getUploaderId(),
                            command.getUsage(),
                            now,
                            now,
                            command.getFileName(),
                            contentType,
                            validated.getSizeBytes()
                        )
                    );
                attempt
                    .record(
                        CreateUploadJobCommand
                            .of(
                                jobId,
                                key,
                                command.getUploaderId(),
                                command.getUsage(),
                                now,
                                now,
                                command.getFileName(),
                                contentType,
                                validated.getSizeBytes()
                            )
                    );
            });
            return CreatePreparedUploadResult.of(attempt.jobId, stored);
        } catch (RuntimeException failure) {
            if (attempt.jobId == null) {
                throw failure;
            }
            throw new PreparedUploadException(attempt.jobId, failure);
        }
    }

    private final class PreparationAttempt {
        private UUID jobId;

        private void record(CreateUploadJobCommand command) {
            jobId = command.getJobId();
            jobs.createUploadJob(command);
        }
    }
}

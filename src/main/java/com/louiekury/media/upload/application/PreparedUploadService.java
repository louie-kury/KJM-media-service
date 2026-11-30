package com.louiekury.media.upload.application;

import com.louiekury.media.storage.application.MediaStorageService;
import com.louiekury.media.storage.application.model.StoredObject;
import com.louiekury.media.upload.application.port.out.UploadJobRepository;
import com.louiekury.media.upload.domain.UploadJob;
import com.louiekury.media.validation.domain.MediaUsage;
import java.io.InputStream;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

public class PreparedUploadService {
    private final MediaStorageService storage;
    private final UploadJobRepository jobs;
    private final String keyPrefix;

    public PreparedUploadService(MediaStorageService storage, UploadJobRepository jobs) {
        this(storage, jobs, "");
    }

    public PreparedUploadService(MediaStorageService storage, UploadJobRepository jobs, String keyPrefix) {
        this.storage = Objects.requireNonNull(storage);
        this.jobs = Objects.requireNonNull(jobs);
        this.keyPrefix = keyPrefix.isEmpty() ? "" : keyPrefix.replaceFirst("/+\\z", "") + "/";
        try {
            UploadJob.validateObjectKey(this.keyPrefix + "00000000-0000-0000-0000-000000000000");
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("invalid S3 key prefix", error);
        }
    }

    /** uploaderId는 신뢰된 호출자가 전달하고 입력 스트림도 호출자가 닫습니다. */
    public Result upload(UUID uploaderId, MediaUsage usage, String filename, String contentType, InputStream input) {
        Objects.requireNonNull(uploaderId, "uploaderId");
        if (filename != null && !filename.isBlank()) {
            UploadJob.validateFileName(filename);
        }
        String key = keyPrefix + UUID.randomUUID();
        var attempt = new PreparationAttempt();
        try {
            StoredObject stored = storage.store(usage, filename, contentType, input, key, validated -> {
                Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
                attempt.record(new UploadJob(UUID.randomUUID(), key, uploaderId, usage, now, now,
                        filename, validated.getType().getMimeType(), validated.getSize()));
            });
            return new Result(attempt.jobId, stored);
        } catch (RuntimeException failure) {
            if (attempt.jobId == null) throw failure;
            throw new PreparedUploadException(attempt.jobId, failure);
        }
    }

    private final class PreparationAttempt {
        private UUID jobId;

        private void record(UploadJob job) {
            // 커밋 응답을 잃어도 원래 작업을 조회할 수 있도록 호출 전에 보존합니다.
            jobId = job.jobId();
            jobs.create(job);
        }
    }

    public record Result(UUID jobId, StoredObject storedObject) {}
}

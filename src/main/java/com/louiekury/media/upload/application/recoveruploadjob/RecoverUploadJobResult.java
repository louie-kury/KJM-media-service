package com.louiekury.media.upload.application.recoveruploadjob;

import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RecoverUploadJobResult {
    public enum Status {
        COMPLETED,
        JOB_NOT_FOUND,
        STORAGE_REJECTED,
        OBJECT_ABSENT,
        MISSING_EXPECTED_METADATA,
        MISSING_OBJECT_METADATA,
        METADATA_MISMATCH,
        OBSERVATION_FAILED,
        COMPLETION_CONFLICT,
        COMPLETION_FAILED
    }

    private final UUID jobId;
    private final Status status;
    private final Instant completedAt;
    private final RuntimeException failure;

    static RecoverUploadJobResult completed(UUID jobId, Instant completedAt) {
        return new RecoverUploadJobResult(jobId, Status.COMPLETED, completedAt, null);
    }

    static RecoverUploadJobResult pending(UUID jobId, Status status) {
        return new RecoverUploadJobResult(jobId, status, null, null);
    }
}

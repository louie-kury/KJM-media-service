package com.louiekury.media.upload.application.port.in.dto;

import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public class RecoverUploadJobResultDto {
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

    public static RecoverUploadJobResultDto completed(UUID jobId, Instant completedAt) {
        return new RecoverUploadJobResultDto(jobId, Status.COMPLETED, completedAt, null);
    }

    public static RecoverUploadJobResultDto pending(UUID jobId, Status status) {
        return new RecoverUploadJobResultDto(jobId, status, null, null);
    }

    public static RecoverUploadJobResultDto observationFailed(UUID jobId, RuntimeException failure) {
        return new RecoverUploadJobResultDto(jobId, Status.OBSERVATION_FAILED, null, failure);
    }

    public static RecoverUploadJobResultDto completionFailed(UUID jobId, RuntimeException failure) {
        return new RecoverUploadJobResultDto(jobId, Status.COMPLETION_FAILED, null, failure);
    }
}

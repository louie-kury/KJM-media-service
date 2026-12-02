package com.louiekury.media.upload.application.port.in.dto;

import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageResultDto;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class CreatePreparedUploadResultDto {
    private final UUID jobId;
    private final CreateMediaStorageResultDto storageResult;
    private final Instant completedAt;

    public static CreatePreparedUploadResultDto of(
        UUID jobId,
        CreateMediaStorageResultDto storageResult,
        Instant completedAt
    ) {
        return builder().jobId(jobId).storageResult(storageResult).completedAt(completedAt).build();
    }
}

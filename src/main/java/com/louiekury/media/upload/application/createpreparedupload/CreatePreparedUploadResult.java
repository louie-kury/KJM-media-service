package com.louiekury.media.upload.application.createpreparedupload;

import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageResult;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class CreatePreparedUploadResult {
    private final UUID jobId;
    private final CreateMediaStorageResult storageResult;
    private final Instant completedAt;

    public static CreatePreparedUploadResult of(
        UUID jobId,
        CreateMediaStorageResult storageResult,
        Instant completedAt
    ) {
        return builder().jobId(jobId).storageResult(storageResult).completedAt(completedAt).build();
    }
}

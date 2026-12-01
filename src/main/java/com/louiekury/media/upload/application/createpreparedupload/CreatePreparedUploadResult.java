package com.louiekury.media.upload.application.createpreparedupload;

import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageResult;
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

    public static CreatePreparedUploadResult of(UUID jobId, CreateMediaStorageResult storageResult) {
        return builder().jobId(jobId).storageResult(storageResult).build();
    }
}

package com.louiekury.media.upload.application.createpreparedupload;

import com.louiekury.media.storage.application.model.StoredObject;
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
    private final StoredObject storedObject;

    public static CreatePreparedUploadResult of(UUID jobId, StoredObject storedObject) {
        return builder().jobId(jobId).storedObject(storedObject).build();
    }
}

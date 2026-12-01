package com.louiekury.media.storage.application;

import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageResult;

public class StoredCleanupException extends RuntimeException {
    private final CreateMediaStorageResult storageResult;
    public StoredCleanupException(CreateMediaStorageResult storageResult, Throwable cause) {
        super("Stored object, but temporary file cleanup failed", cause);
        this.storageResult = storageResult;
    }
    public CreateMediaStorageResult getStorageResult() {
        return storageResult;
    }
}

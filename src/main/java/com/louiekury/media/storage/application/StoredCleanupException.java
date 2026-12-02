package com.louiekury.media.storage.application;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageResult;

public class StoredCleanupException extends BusinessException {
    private final CreateMediaStorageResult storageResult;

    public StoredCleanupException(CreateMediaStorageResult storageResult, Throwable cause) {
        super(ErrorCode.STORED_CLEANUP_FAILED, cause);
        this.storageResult = storageResult;
    }

    public CreateMediaStorageResult getStorageResult() {
        return storageResult;
    }
}

package com.louiekury.media.storage.application;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageResultDto;

public class StoredCleanupException extends BusinessException {
    private final CreateMediaStorageResultDto storageResult;

    public StoredCleanupException(CreateMediaStorageResultDto storageResult, Throwable cause) {
        super(ErrorCode.STORED_CLEANUP_FAILED, cause);
        this.storageResult = storageResult;
    }

    public CreateMediaStorageResultDto getStorageResult() {
        return storageResult;
    }
}

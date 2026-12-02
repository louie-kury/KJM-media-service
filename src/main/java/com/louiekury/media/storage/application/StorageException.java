package com.louiekury.media.storage.application;

import com.louiekury.media.domain.exception.BusinessException;
public class StorageException extends BusinessException {
    private final StorageFailure failure;
    private final String key;

    public StorageException(StorageFailure failure, String key) {
        this(failure, key, null);
    }

    public StorageException(StorageFailure failure, String key, Throwable cause) {
        super(failure.getErrorCode(), cause);
        this.failure = failure;
        this.key = key;
    }

    public StorageFailure getFailure() {
        return failure;
    }

    public String getKey() {
        return key;
    }
}

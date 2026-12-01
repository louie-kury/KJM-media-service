package com.louiekury.media.storage.application;

import com.louiekury.media.domain.exception.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum StorageFailure {
    TEMPORARY_FILE_ERROR(ErrorCode.TEMPORARY_FILE_ERROR),
    KEY_CONFLICT(ErrorCode.STORAGE_KEY_CONFLICT),
    STORAGE_CONCURRENT_CONFLICT(ErrorCode.STORAGE_CONCURRENT_CONFLICT),
    STORAGE_REJECTED(ErrorCode.STORAGE_REJECTED),
    STORAGE_OUTCOME_UNKNOWN(ErrorCode.STORAGE_OUTCOME_UNKNOWN),
    OBJECT_NOT_FOUND(ErrorCode.OBJECT_NOT_FOUND),
    STORAGE_READ_ERROR(ErrorCode.STORAGE_READ_ERROR);

    private final ErrorCode errorCode;
}

package com.louiekury.media.validation.domain;

import com.louiekury.media.domain.exception.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum ValidationFailure {
    UNSUPPORTED_USAGE(ErrorCode.UNSUPPORTED_USAGE),
    UNSUPPORTED_TYPE(ErrorCode.UNSUPPORTED_TYPE),
    EMPTY_FILE(ErrorCode.EMPTY_FILE),
    UNKNOWN_CONTENT(ErrorCode.UNKNOWN_CONTENT),
    TYPE_MISMATCH(ErrorCode.TYPE_MISMATCH),
    FILE_TOO_LARGE(ErrorCode.FILE_TOO_LARGE),
    READ_ERROR(ErrorCode.VALIDATION_READ_ERROR),
    WRITE_ERROR(ErrorCode.VALIDATION_WRITE_ERROR);

    private final ErrorCode errorCode;
}

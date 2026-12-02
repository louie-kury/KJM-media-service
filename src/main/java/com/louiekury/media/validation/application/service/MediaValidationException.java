package com.louiekury.media.validation.application.service;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.validation.domain.ValidationFailure;

public class MediaValidationException extends BusinessException {
    private final ValidationFailure reason;

    public MediaValidationException(ValidationFailure reason) {
        this(reason, null);
    }

    public MediaValidationException(ValidationFailure reason, Throwable cause) {
        super(reason.getErrorCode(), cause);
        this.reason = reason;
    }

    public ValidationFailure getReason() {
        return reason;
    }
}

package com.louiekury.media.upload.application;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import java.util.UUID;

/** 준비 기록을 시도한 뒤 발생한 오류입니다. jobId로 확인하고 원래 오류로 실패 유형을 구분합니다. */
public final class PreparedUploadException extends BusinessException {
    private final UUID jobId;

    public PreparedUploadException(UUID jobId, RuntimeException cause) {
        super(
            cause instanceof BusinessException business ? business.getErrorCode() : ErrorCode.PREPARED_UPLOAD_FAILED,
            cause
        );
        this.jobId = jobId;
    }

    public UUID getJobId() {
        return jobId;
    }
}

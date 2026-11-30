package com.louiekury.media.upload.application;

import java.util.UUID;

/** 준비 기록을 시도한 뒤 발생한 오류입니다. jobId로 확인하고 원래 오류로 실패 유형을 구분합니다. */
public final class PreparedUploadException extends RuntimeException {
    private final UUID jobId;

    public PreparedUploadException(UUID jobId, RuntimeException cause) {
        super("Prepared upload failed", cause);
        this.jobId = jobId;
    }

    public UUID getJobId() {
        return jobId;
    }
}

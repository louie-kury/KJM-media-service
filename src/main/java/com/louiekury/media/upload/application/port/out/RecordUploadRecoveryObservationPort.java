package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.application.port.in.dto.RecoverUploadJobResultDto.Status;
import java.time.Instant;
import java.util.UUID;

public interface RecordUploadRecoveryObservationPort {
    // 오류 원문이 저장되지 않도록 작업 ID와 사유 코드, 검사 시각만 전달한다.
    void record(UUID jobId, Status status, Instant observedAt);
}

package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.application.port.in.dto.RecoverUploadJobResultDto.Status;
import java.time.Instant;
import java.util.UUID;

public interface RecordUploadRecoveryObservationPort {
    void record(UUID jobId, Status status, Instant observedAt);
}

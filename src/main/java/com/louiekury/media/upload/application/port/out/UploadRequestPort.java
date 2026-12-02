package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.domain.UploadJob;
import java.util.Optional;
import java.util.UUID;

public interface UploadRequestPort {
    Optional<UploadJob> findUploadJobByRequest(UUID uploaderId, String idempotencyKey);

    void recordStorageRejection(UUID jobId);
}

package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageResultDto;
import com.louiekury.media.upload.application.model.DirectUploadSession;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface PublishDirectMediaPort {
    Optional<UploadMediaResultDto> findDirectUpload(UUID uploadId);

    Optional<UploadMediaResultDto> completeDirectUpload(
        DirectUploadSession session,
        UUID token,
        CreateMediaStorageResultDto stored,
        Instant completedAt
    );
}

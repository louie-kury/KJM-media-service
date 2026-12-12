package com.louiekury.media.upload.application.port.in.command;

import com.louiekury.media.upload.application.port.in.dto.DirectUploadStartRequestDto;
import com.louiekury.media.upload.application.port.in.dto.DirectUploadStartResultDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import java.util.Optional;
import java.util.UUID;

public interface DirectUploadUseCase {
    boolean hasSession(UUID uploaderId, String idempotencyKey);

    DirectUploadStartResultDto start(DirectUploadStartRequestDto request);

    Optional<UploadMediaResultDto> complete(UUID uploaderId, UUID uploadId);
}

package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageResultDto;
import com.louiekury.media.upload.application.model.MultipartUploadResult;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaRequestDto;
import java.util.Optional;
import java.util.UUID;

public interface PublishMediaPort {
    Optional<MultipartUploadResult> findMultipartUpload(UUID uploaderId, String idempotencyKey);

    MultipartUploadResult publishMultipartUpload(UploadMediaRequestDto request, CreateMediaStorageResultDto stored);
}

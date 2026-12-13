package com.louiekury.media.upload.application.port.in.query;

import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import java.util.UUID;

public interface GetProfilePhotoAttachmentUseCase {
    UploadMediaResultDto getAttachment(UUID accountId, UUID mediaId);
}

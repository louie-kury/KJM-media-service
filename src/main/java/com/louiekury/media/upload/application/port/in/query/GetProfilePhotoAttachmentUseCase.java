package com.louiekury.media.upload.application.port.in.query;

import com.louiekury.media.upload.application.port.in.dto.ProfilePhotoAttachmentResultDto;
import java.util.UUID;

public interface GetProfilePhotoAttachmentUseCase {
    ProfilePhotoAttachmentResultDto getAttachment(UUID accountId, UUID mediaId);
}

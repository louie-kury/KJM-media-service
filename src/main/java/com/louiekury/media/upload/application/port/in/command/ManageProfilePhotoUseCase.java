package com.louiekury.media.upload.application.port.in.command;

import com.louiekury.media.upload.application.port.in.dto.ProfilePhotoAttachmentResultDto;
import java.util.UUID;

public interface ManageProfilePhotoUseCase {
    ProfilePhotoAttachmentResultDto attach(UUID accountId, UUID mediaId);
}

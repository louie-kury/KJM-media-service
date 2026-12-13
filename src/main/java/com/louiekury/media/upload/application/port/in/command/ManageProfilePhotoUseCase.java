package com.louiekury.media.upload.application.port.in.command;

import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import java.util.UUID;

public interface ManageProfilePhotoUseCase {
    UploadMediaResultDto attach(UUID accountId, UUID mediaId);
}

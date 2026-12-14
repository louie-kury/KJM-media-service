package com.louiekury.media.upload.application.port.in.query;

import com.louiekury.media.upload.application.port.in.dto.PetProfilePhotoRequestDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;

public interface GetPetProfilePhotoAttachmentUseCase {
    UploadMediaResultDto getAttachment(PetProfilePhotoRequestDto request);
}

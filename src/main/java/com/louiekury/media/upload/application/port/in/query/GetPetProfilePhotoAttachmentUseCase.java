package com.louiekury.media.upload.application.port.in.query;

import com.louiekury.media.upload.application.port.in.dto.PetProfilePhotoRequestDto;
import com.louiekury.media.upload.application.port.in.dto.ProfilePhotoAttachmentResultDto;

public interface GetPetProfilePhotoAttachmentUseCase {
    ProfilePhotoAttachmentResultDto getAttachment(PetProfilePhotoRequestDto request);
}

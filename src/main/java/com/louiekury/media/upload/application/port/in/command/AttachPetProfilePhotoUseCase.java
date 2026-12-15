package com.louiekury.media.upload.application.port.in.command;

import com.louiekury.media.upload.application.port.in.dto.PetProfilePhotoRequestDto;
import com.louiekury.media.upload.application.port.in.dto.ProfilePhotoAttachmentResultDto;

public interface AttachPetProfilePhotoUseCase {
    ProfilePhotoAttachmentResultDto attach(PetProfilePhotoRequestDto request);
}

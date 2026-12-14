package com.louiekury.media.upload.application.port.in.command;

import com.louiekury.media.upload.application.port.in.dto.PetProfilePhotoRequestDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;

public interface AttachPetProfilePhotoUseCase {
    UploadMediaResultDto attach(PetProfilePhotoRequestDto request);
}

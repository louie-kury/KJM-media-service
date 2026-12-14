package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.upload.application.port.in.command.AttachPetProfilePhotoUseCase;
import com.louiekury.media.upload.application.port.in.dto.PetProfilePhotoRequestDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.out.PetProfilePhotoStorePort;
import org.springframework.stereotype.Service;

@Service
public class AttachPetProfilePhotoService implements AttachPetProfilePhotoUseCase {
    private final PetProfilePhotoStorePort media;

    public AttachPetProfilePhotoService(PetProfilePhotoStorePort media) {
        this.media = media;
    }

    @Override
    public UploadMediaResultDto attach(PetProfilePhotoRequestDto request) {
        return media.attachPetPhoto(request.getMediaId(), request.getOwnerId(), request.getPetId());
    }
}

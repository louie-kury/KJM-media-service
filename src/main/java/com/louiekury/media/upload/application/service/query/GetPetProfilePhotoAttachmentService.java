package com.louiekury.media.upload.application.service.query;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.port.in.dto.PetProfilePhotoRequestDto;
import com.louiekury.media.upload.application.port.in.dto.ProfilePhotoAttachmentResultDto;
import com.louiekury.media.upload.application.port.in.query.GetPetProfilePhotoAttachmentUseCase;
import com.louiekury.media.upload.application.service.MediaAccess;
import org.springframework.stereotype.Service;

@Service
public class GetPetProfilePhotoAttachmentService implements GetPetProfilePhotoAttachmentUseCase {
    private final MediaAccess media;

    public GetPetProfilePhotoAttachmentService(MediaAccess media) {
        this.media = media;
    }

    @Override
    public ProfilePhotoAttachmentResultDto getAttachment(PetProfilePhotoRequestDto request) {
        return media
            .find(request.getMediaId())
            .filter(
                entry -> entry.isPetProfilePhotoOf(request.getPetId())
                    && request.getOwnerId().equals(entry.getUploaderId())
            )
            .map(entry -> new ProfilePhotoAttachmentResultDto(entry.getDetail(), entry.getAttachmentId()))
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }
}

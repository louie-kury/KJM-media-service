package com.louiekury.media.upload.application.service.query;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.model.MediaAccessEntry;
import com.louiekury.media.upload.application.port.in.dto.PetProfilePhotoRequestDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.in.query.GetPetProfilePhotoAttachmentUseCase;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import org.springframework.stereotype.Service;

@Service
public class GetPetProfilePhotoAttachmentService implements GetPetProfilePhotoAttachmentUseCase {
    private final MediaAccessStorePort media;

    public GetPetProfilePhotoAttachmentService(MediaAccessStorePort media) {
        this.media = media;
    }

    @Override
    public UploadMediaResultDto getAttachment(PetProfilePhotoRequestDto request) {
        return media
            .find(request.getMediaId())
            .filter(
                entry -> entry.isPetProfilePhotoOf(request.getPetId())
                    && request.getOwnerId().equals(entry.getUploaderId())
            )
            .map(MediaAccessEntry::getDetail)
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }
}

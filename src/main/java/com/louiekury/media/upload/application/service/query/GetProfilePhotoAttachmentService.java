package com.louiekury.media.upload.application.service.query;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.model.MediaAccessEntry;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.in.query.GetProfilePhotoAttachmentUseCase;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class GetProfilePhotoAttachmentService implements GetProfilePhotoAttachmentUseCase {
    private final MediaAccessStorePort media;

    public GetProfilePhotoAttachmentService(MediaAccessStorePort media) {
        this.media = media;
    }

    @Override
    public UploadMediaResultDto getAttachment(UUID accountId, UUID mediaId) {
        return media
            .find(mediaId)
            .filter(entry -> entry.isProfilePhotoOf(accountId))
            .map(MediaAccessEntry::getDetail)
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }
}

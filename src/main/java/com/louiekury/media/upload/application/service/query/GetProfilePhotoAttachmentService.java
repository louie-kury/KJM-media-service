package com.louiekury.media.upload.application.service.query;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.port.in.dto.ProfilePhotoAttachmentResultDto;
import com.louiekury.media.upload.application.port.in.query.GetProfilePhotoAttachmentUseCase;
import com.louiekury.media.upload.application.service.MediaAccess;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class GetProfilePhotoAttachmentService implements GetProfilePhotoAttachmentUseCase {
    private final MediaAccess media;

    public GetProfilePhotoAttachmentService(MediaAccess media) {
        this.media = media;
    }

    @Override
    public ProfilePhotoAttachmentResultDto getAttachment(UUID accountId, UUID mediaId) {
        return media
            .find(mediaId)
            .filter(entry -> entry.isProfilePhotoOf(accountId))
            .map(entry -> new ProfilePhotoAttachmentResultDto(entry.getDetail(), entry.getAttachmentId()))
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }
}

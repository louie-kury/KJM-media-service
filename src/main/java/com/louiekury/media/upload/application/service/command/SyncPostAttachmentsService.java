package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.port.in.command.SyncPostAttachmentsUseCase;
import com.louiekury.media.upload.application.port.in.dto.SyncPostAttachmentsRequestDto;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class SyncPostAttachmentsService implements SyncPostAttachmentsUseCase {
    private final ApplyPostAttachmentList applyPostAttachmentListService;

    public SyncPostAttachmentsService(ApplyPostAttachmentList applyPostAttachmentListService) {
        this.applyPostAttachmentListService = applyPostAttachmentListService;
    }

    @Override
    public void sync(SyncPostAttachmentsRequestDto request) {
        applyPostAttachmentListService.apply(request, validate(request));
    }

    static Set<UUID> validate(SyncPostAttachmentsRequestDto request) {
        List<UUID> requested = request.getMediaIds();
        if (request.getPostId() == null || request.getUploaderId() == null || requested == null
            || requested.size() > SyncPostAttachmentsRequestDto.MAX_ATTACHMENTS
            || requested.stream().anyMatch(Objects::isNull)) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
        }
        Set<UUID> requestedIds = new HashSet<>(requested);
        if (requestedIds.size() != requested.size()) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
        }

        return requestedIds;
    }
}

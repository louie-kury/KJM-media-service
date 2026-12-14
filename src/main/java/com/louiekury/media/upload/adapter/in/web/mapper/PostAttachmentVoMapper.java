package com.louiekury.media.upload.adapter.in.web.mapper;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.adapter.in.web.vo.SyncPostAttachmentsRequestVo;
import com.louiekury.media.upload.application.port.in.dto.SyncPostAttachmentsRequestDto;
import java.util.List;
import java.util.UUID;

public final class PostAttachmentVoMapper {
    private PostAttachmentVoMapper() {
    }

    public static SyncPostAttachmentsRequestDto toSyncRequest(String postId, SyncPostAttachmentsRequestVo request) {
        List<UUID> mediaIds = request.getMediaIds().stream().map(PostAttachmentVoMapper::requireUuid).toList();
        return new SyncPostAttachmentsRequestDto(requireUuid(postId), requireUuid(request.getUploaderId()), mediaIds);
    }

    public static UUID requireUuid(String value) {
        if (value == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
        }
        try {
            UUID uuid = UUID.fromString(value);
            if (uuid.toString().equalsIgnoreCase(value)) {
                return uuid;
            }
        } catch (IllegalArgumentException malformedUuid) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
        }
        throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
    }
}

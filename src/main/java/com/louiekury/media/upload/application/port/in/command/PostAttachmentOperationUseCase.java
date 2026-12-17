package com.louiekury.media.upload.application.port.in.command;

import com.louiekury.media.upload.application.port.in.dto.SyncPostAttachmentsRequestDto;
import java.util.UUID;

public interface PostAttachmentOperationUseCase {
    void link(String key, UUID postId, UUID mediaId, UUID uploaderId);

    void replace(String key, SyncPostAttachmentsRequestDto request);

    void retain(String key, UUID postId);
}

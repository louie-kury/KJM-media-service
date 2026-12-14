package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.upload.application.port.in.dto.SyncPostAttachmentsRequestDto;
import java.util.Set;
import java.util.UUID;

interface ApplyPostAttachmentList {
    void apply(SyncPostAttachmentsRequestDto request, Set<UUID> requestedIds);
}

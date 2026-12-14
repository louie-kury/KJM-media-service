package com.louiekury.media.upload.application.port.in.command;

import com.louiekury.media.upload.application.port.in.dto.SyncPostAttachmentsRequestDto;

public interface SyncPostAttachmentsUseCase {
    void sync(SyncPostAttachmentsRequestDto request);
}

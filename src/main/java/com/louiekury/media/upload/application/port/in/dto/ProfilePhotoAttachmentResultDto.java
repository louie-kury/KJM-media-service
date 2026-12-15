package com.louiekury.media.upload.application.port.in.dto;

import java.util.UUID;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public class ProfilePhotoAttachmentResultDto {
    private final UploadMediaResultDto detail;
    private final UUID attachmentId;

    public UUID getMediaId() {
        return detail.getMediaId();
    }
}

package com.louiekury.media.upload.adapter.in.web.vo;

import java.util.UUID;
import lombok.Getter;

@Getter
public class ProfilePhotoAttachmentResponseVo extends MediaRefResponseVo {
    private final UUID attachmentId;

    public ProfilePhotoAttachmentResponseVo(MediaRefResponseVo reference, UUID attachmentId) {
        super(
            reference.getMediaId(),
            reference.getFileName(),
            reference.getContentType(),
            reference.getFileSize(),
            reference.getFileUrl()
        );
        this.attachmentId = attachmentId;
    }
}

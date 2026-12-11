package com.louiekury.media.upload.application.port.in.dto;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public class PostAttachmentResultDto {
    private final String targetUuid;
    private final String mediaId;
    private final long sortOrder;
}

package com.louiekury.media.upload.adapter.in.web.vo;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public class PostAttachmentItemVo {
    private final String targetUuid;
    private final String mediaId;
    private final long sortOrder;
}

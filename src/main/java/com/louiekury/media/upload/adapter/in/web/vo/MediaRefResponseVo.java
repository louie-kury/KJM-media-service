package com.louiekury.media.upload.adapter.in.web.vo;

import java.util.UUID;
import lombok.Getter;

@Getter
public class MediaRefResponseVo {
    private final UUID mediaId;
    private final String fileName;
    private final String contentType;
    private final long fileSize;
    private final String fileUrl;

    public MediaRefResponseVo(UUID mediaId, String fileName, String contentType, long fileSize, String fileUrl) {
        this.mediaId = mediaId;
        this.fileName = fileName;
        this.contentType = contentType;
        this.fileSize = fileSize;
        this.fileUrl = fileUrl;
    }
}

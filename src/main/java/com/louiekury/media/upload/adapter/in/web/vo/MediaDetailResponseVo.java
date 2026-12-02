package com.louiekury.media.upload.adapter.in.web.vo;

import com.louiekury.media.shared.MediaUsage;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;

@Getter
@Schema(name = "MediaDetailResponse")
public class MediaDetailResponseVo {
    private final UUID mediaId;
    private final String fileName;
    private final String contentType;
    private final long fileSize;
    private final String fileUrl;
    private final MediaUsage usage;
    private final String status;
    private final Instant createdAt;

    public MediaDetailResponseVo(
        UUID mediaId,
        String fileName,
        String contentType,
        long fileSize,
        String fileUrl,
        MediaUsage usage,
        String status,
        Instant createdAt
    ) {
        this.mediaId = mediaId;
        this.fileName = fileName;
        this.contentType = contentType;
        this.fileSize = fileSize;
        this.fileUrl = fileUrl;
        this.usage = usage;
        this.status = status;
        this.createdAt = createdAt;
    }
}

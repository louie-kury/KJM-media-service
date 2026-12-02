package com.louiekury.media.upload.adapter.in.web.mapper;

import com.louiekury.media.upload.adapter.in.web.vo.MediaDetailResponseVo;
import com.louiekury.media.upload.application.port.in.dto.GetPublishedMediaResultDto;
import com.louiekury.media.upload.application.uploadmedia.UploadMediaResult;
import java.net.URI;

public final class MediaVoMapper {
    private MediaVoMapper() {
    }

    public static MediaDetailResponseVo toMediaDetailResponseVo(GetPublishedMediaResultDto result, URI location) {
        return toMediaDetailResponseVo(result.getDetail(), location);
    }

    public static MediaDetailResponseVo toMediaDetailResponseVo(UploadMediaResult detail, URI location) {
        return new MediaDetailResponseVo(
            detail.getMediaId(),
            detail.getFileName(),
            detail.getContentType(),
            detail.getFileSizeBytes(),
            location + "/file",
            detail.getUsage(),
            "READY",
            detail.getCreatedAt()
        );
    }
}

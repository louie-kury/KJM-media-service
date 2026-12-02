package com.louiekury.media.upload.application.port.in.dto;

import com.louiekury.media.upload.application.uploadmedia.UploadMediaResult;
import lombok.Getter;

@Getter
public class GetPublishedMediaResultDto {
    private final UploadMediaResult detail;
    private final String objectKey;
    private final boolean publicFile;

    public GetPublishedMediaResultDto(UploadMediaResult detail, String objectKey, boolean publicFile) {
        this.detail = detail;
        this.objectKey = objectKey;
        this.publicFile = publicFile;
    }
}

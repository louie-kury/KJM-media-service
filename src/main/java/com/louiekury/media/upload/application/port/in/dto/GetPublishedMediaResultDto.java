package com.louiekury.media.upload.application.port.in.dto;

import lombok.Getter;

@Getter
public class GetPublishedMediaResultDto {
    private final UploadMediaResultDto detail;
    private final String objectKey;
    private final boolean publicFile;

    public GetPublishedMediaResultDto(UploadMediaResultDto detail, String objectKey, boolean publicFile) {
        this.detail = detail;
        this.objectKey = objectKey;
        this.publicFile = publicFile;
    }
}

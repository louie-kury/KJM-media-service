package com.louiekury.media.upload.application.model;

import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public class MultipartUploadResult {
    private final UploadMediaResultDto detail;
    private final String checksumSha256;
}

package com.louiekury.media.upload.application.model;

import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import java.util.UUID;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public final class MediaAccessEntry {
    private final UploadMediaResultDto detail;
    private final UUID uploaderId;
    private final String objectKey;
    private final String targetType;
    private final UUID targetId;
}

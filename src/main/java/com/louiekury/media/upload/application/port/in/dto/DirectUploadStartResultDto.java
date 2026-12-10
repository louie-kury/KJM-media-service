package com.louiekury.media.upload.application.port.in.dto;

import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public class DirectUploadStartResultDto {
    private final UUID uploadId;
    private final String uploadUrl;
    private final Instant uploadUrlExpiresAt;
    private final Instant sessionExpiresAt;
    private final boolean created;
}

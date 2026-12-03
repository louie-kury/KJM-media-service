package com.louiekury.media.upload.application.port.in.dto;

import com.louiekury.media.shared.MediaUsage;
import java.util.UUID;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public class DirectUploadStartRequestDto {
    private final UUID uploaderId;
    private final String idempotencyKey;
    private final MediaUsage usage;
    private final String fileName;
    private final String contentType;
    private final Long fileSize;
}

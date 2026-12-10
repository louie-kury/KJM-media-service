package com.louiekury.media.upload.application.port.in.dto;

import com.louiekury.media.shared.MediaUsage;
import java.io.InputStream;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public class UploadMediaRequestDto {
    private final UUID uploaderId;
    private final MediaUsage usage;
    private final String fileName;
    private final String contentType;
    private final InputStream input;
    private final String idempotencyKey;

    public static UploadMediaRequestDto of(
        UUID uploaderId,
        MediaUsage usage,
        String fileName,
        String contentType,
        InputStream input,
        String idempotencyKey
    ) {
        return new UploadMediaRequestDto(uploaderId, usage, fileName, contentType, input, idempotencyKey);
    }
}

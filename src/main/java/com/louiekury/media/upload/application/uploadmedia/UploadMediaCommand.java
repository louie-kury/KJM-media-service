package com.louiekury.media.upload.application.uploadmedia;

import com.louiekury.media.shared.MediaUsage;
import java.io.InputStream;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public class UploadMediaCommand {
    private final UUID uploaderId;
    private final MediaUsage usage;
    private final String fileName;
    private final String contentType;
    private final InputStream input;
    private final String idempotencyKey;

    public static UploadMediaCommand of(
        UUID uploaderId,
        MediaUsage usage,
        String fileName,
        String contentType,
        InputStream input,
        String idempotencyKey
    ) {
        return new UploadMediaCommand(uploaderId, usage, fileName, contentType, input, idempotencyKey);
    }
}

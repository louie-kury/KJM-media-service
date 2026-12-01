package com.louiekury.media.upload.application.createpreparedupload;

import com.louiekury.media.shared.MediaUsage;
import java.io.InputStream;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class CreatePreparedUploadCommand {
    private final UUID uploaderId;
    private final MediaUsage usage;
    private final String fileName;
    private final String contentType;
    private final InputStream input;
    private final String idempotencyKey;

    public static CreatePreparedUploadCommand of(
        UUID uploaderId,
        MediaUsage usage,
        String fileName,
        String contentType,
        InputStream input
    ) {
        return of(uploaderId, usage, fileName, contentType, input, null);
    }

    public static CreatePreparedUploadCommand of(
        UUID uploaderId,
        MediaUsage usage,
        String fileName,
        String contentType,
        InputStream input,
        String idempotencyKey
    ) {
        return builder()
            .uploaderId(uploaderId)
            .usage(usage)
            .fileName(fileName)
            .contentType(contentType)
            .input(input)
            .idempotencyKey(idempotencyKey)
            .build();
    }
}

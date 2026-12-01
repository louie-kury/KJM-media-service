package com.louiekury.media.upload.application.uploadmedia;

import com.louiekury.media.shared.MediaUsage;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public class UploadMediaResult {
    private final UUID mediaId;
    private final String fileName;
    private final String contentType;
    private final long fileSizeBytes;
    private final MediaUsage usage;
    private final Instant createdAt;

    public static UploadMediaResult of(
        UUID mediaId,
        String fileName,
        String contentType,
        long fileSizeBytes,
        MediaUsage usage,
        Instant createdAt
    ) {
        return new UploadMediaResult(mediaId, fileName, contentType, fileSizeBytes, usage, createdAt);
    }
}

package com.louiekury.media.upload.adapter.in.web.response;

import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.application.uploadmedia.UploadMediaResult;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public class MediaDetailResponse {
    private final UUID mediaId;
    private final String fileName;
    private final String contentType;
    private final long fileSize;
    private final String fileUrl;
    private final MediaUsage usage;
    private final String status;
    private final Instant createdAt;

    public static MediaDetailResponse from(UploadMediaResult uploaded, URI location) {
        return new MediaDetailResponse(
            uploaded.getMediaId(),
            uploaded.getFileName(),
            uploaded.getContentType(),
            uploaded.getFileSizeBytes(),
            location + "/file",
            uploaded.getUsage(),
            "READY",
            uploaded.getCreatedAt()
        );
    }
}

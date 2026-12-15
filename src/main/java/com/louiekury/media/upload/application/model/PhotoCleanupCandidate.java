package com.louiekury.media.upload.application.model;

import lombok.Getter;

@Getter
public final class PhotoCleanupCandidate {
    private final long mediaId;
    private final String objectKey;

    public PhotoCleanupCandidate(long mediaId, String objectKey) {
        this.mediaId = mediaId;
        this.objectKey = objectKey;
    }
}

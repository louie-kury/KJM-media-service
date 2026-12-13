package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.application.model.MediaAccessEntry;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import java.util.Optional;
import java.util.UUID;

public interface MediaAccessStorePort {
    Optional<MediaAccessEntry> find(UUID mediaId);

    void abandon(UUID mediaId, UUID uploaderId);

    void attachPost(UUID mediaId, UUID uploaderId, UUID postId);

    UploadMediaResultDto attachProfile(UUID mediaId, UUID accountId);
}

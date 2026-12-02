package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.application.model.MediaAccessEntry;
import java.util.Optional;
import java.util.UUID;

public interface MediaAccessStorePort {
    Optional<MediaAccessEntry> find(UUID mediaId);

    void abandon(UUID mediaId, UUID uploaderId);

    void attachPost(UUID mediaId, UUID uploaderId, UUID postId);
}

package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.application.model.LockedMediaAccess;
import com.louiekury.media.upload.application.model.MediaAccessEntry;
import java.util.Optional;
import java.util.UUID;

public interface MediaAccessStorePort {
    Optional<MediaAccessEntry> find(UUID mediaId);

    Optional<LockedMediaAccess> lockAccess(UUID mediaId);

    void markAbandoned(long id);

    void appendPostPhoto(UUID postId, long id);

    UUID insertProfilePhoto(long id, String targetType, UUID targetId);
}

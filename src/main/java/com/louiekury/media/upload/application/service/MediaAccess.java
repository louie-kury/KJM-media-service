package com.louiekury.media.upload.application.service;

import com.louiekury.media.upload.application.model.MediaAccessEntry;
import java.util.Optional;
import java.util.UUID;

public interface MediaAccess {
    Optional<MediaAccessEntry> find(UUID mediaId);
}

package com.louiekury.media.upload.application.port.in.command;

import java.util.UUID;

public interface AbandonMediaUseCase {
    void abandonMedia(UUID mediaId, UUID viewerId);
}

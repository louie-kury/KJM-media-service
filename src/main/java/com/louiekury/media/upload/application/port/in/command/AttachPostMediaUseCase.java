package com.louiekury.media.upload.application.port.in.command;

import java.util.UUID;

public interface AttachPostMediaUseCase {
    void attachPostMedia(UUID postId, UUID mediaId, UUID uploaderId);
}

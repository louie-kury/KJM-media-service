package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.upload.application.port.in.command.AbandonMediaUseCase;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class AbandonMediaService implements AbandonMediaUseCase {
    private final MediaAccessStorePort media;

    public AbandonMediaService(MediaAccessStorePort media) {
        this.media = media;
    }

    @Override
    public void abandonMedia(UUID mediaId, UUID viewerId) {
        media.abandon(mediaId, viewerId);
    }
}

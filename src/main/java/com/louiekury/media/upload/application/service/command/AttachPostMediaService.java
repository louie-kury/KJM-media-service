package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.upload.application.port.in.command.AttachPostMediaUseCase;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class AttachPostMediaService implements AttachPostMediaUseCase {
    private final MediaAccessStorePort media;

    public AttachPostMediaService(MediaAccessStorePort media) {
        this.media = media;
    }

    @Override
    public void attachPostMedia(UUID postId, UUID mediaId, UUID uploaderId) {
        media.attachPost(mediaId, uploaderId, postId);
    }
}

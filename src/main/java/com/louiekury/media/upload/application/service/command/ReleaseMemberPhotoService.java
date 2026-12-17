package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.upload.application.port.in.command.ReleaseMemberPhotoUseCase;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReleaseMemberPhotoService implements ReleaseMemberPhotoUseCase {
    private final MediaAccessStorePort media;

    public ReleaseMemberPhotoService(MediaAccessStorePort media) {
        this.media = media;
    }

    @Override
    @Transactional
    public void release(UUID accountId, UUID attachmentId, Instant releasedAt) {
        media.recordMemberRelease(accountId, attachmentId, releasedAt);
    }
}

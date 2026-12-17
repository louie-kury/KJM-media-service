package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.upload.application.port.in.command.ApplyMemberProfilePhotoUseCase;
import com.louiekury.media.upload.application.port.out.MemberProfilePhotoStorePort;
import com.louiekury.media.upload.application.port.out.MemberProfilePhotoStorePort.EventState;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ApplyMemberProfilePhotoService implements ApplyMemberProfilePhotoUseCase {
    private final MemberProfilePhotoStorePort photos;

    public ApplyMemberProfilePhotoService(MemberProfilePhotoStorePort photos) {
        this.photos = photos;
    }

    @Override
    @Transactional
    public void apply(
        UUID accountId,
        UUID mediaId,
        boolean withdrawn,
        UUID eventId,
        int partition,
        long offset,
        Instant occurredAt
    ) {
        EventState state = photos.lockEvent(accountId, eventId, partition, offset);
        if (state == EventState.READY) {
            photos.saveEvent(accountId, withdrawn ? null : mediaId, withdrawn, eventId, partition, offset, occurredAt);
        }
    }
}

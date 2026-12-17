package com.louiekury.media.upload.application.port.out;

import java.time.Instant;
import java.util.UUID;

public interface MemberProfilePhotoStorePort {
    boolean isCurrent(UUID accountId, UUID mediaId);

    EventState lockEvent(UUID accountId, UUID eventId, int partition, long offset);

    void saveEvent(
        UUID accountId,
        UUID mediaId,
        boolean withdrawn,
        UUID eventId,
        int partition,
        long offset,
        Instant occurredAt
    );

    enum EventState {
        READY,
        WITHDRAWN,
        ALREADY_APPLIED
    }
}

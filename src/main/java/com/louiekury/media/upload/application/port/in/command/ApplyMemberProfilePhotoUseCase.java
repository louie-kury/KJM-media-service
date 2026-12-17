package com.louiekury.media.upload.application.port.in.command;

import java.time.Instant;
import java.util.UUID;

public interface ApplyMemberProfilePhotoUseCase {
    void apply(
        UUID accountId,
        UUID mediaId,
        boolean withdrawn,
        UUID eventId,
        int partition,
        long offset,
        Instant occurredAt
    );
}

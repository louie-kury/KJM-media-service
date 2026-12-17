package com.louiekury.media.upload.application.port.in.command;

import java.time.Instant;
import java.util.UUID;

public interface ReleaseMemberPhotoUseCase {
    void release(UUID accountId, UUID attachmentId, Instant releasedAt);
}

package com.louiekury.media.upload.adapter.out.mysql.repository;

import java.time.LocalDateTime;

public interface LockedPostAttachmentMediaRow {
    long getId();

    String getUploaderId();

    String getMediaUsage();

    LocalDateTime getAbandonedAt();

    LocalDateTime getDeletedAt();

    String getTargetType();

    String getTargetId();

    Long getSortOrder();
}

package com.louiekury.media.upload.adapter.out.mysql.repository;

import java.time.LocalDateTime;

public interface PublishedMediaAccessRow {
    Long getId();

    String getPublicId();

    String getUploaderId();

    String getObjectKey();

    String getMediaUsage();

    String getFileName();

    String getContentType();

    long getFileSize();

    LocalDateTime getCreatedAt();

    LocalDateTime getAbandonedAt();

    String getTargetType();

    String getTargetId();

    String getAttachmentId();
}

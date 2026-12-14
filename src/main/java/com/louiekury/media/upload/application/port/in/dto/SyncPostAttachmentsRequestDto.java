package com.louiekury.media.upload.application.port.in.dto;

import java.util.List;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class SyncPostAttachmentsRequestDto {
    public static final int MAX_ATTACHMENTS = 5;

    private final UUID postId;
    private final UUID uploaderId;
    private final List<UUID> mediaIds;
}

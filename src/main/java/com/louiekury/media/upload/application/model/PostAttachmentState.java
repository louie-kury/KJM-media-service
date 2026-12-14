package com.louiekury.media.upload.application.model;

import com.louiekury.media.shared.MediaUsage;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class PostAttachmentState {
    private final long id;
    private final UUID uploaderId;
    private final boolean available;
    private final MediaUsage usage;
    private final String targetType;
    private final UUID targetId;
    private final Long sortOrder;
}

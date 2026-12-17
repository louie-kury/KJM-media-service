package com.louiekury.media.upload.application.port.out;

import java.util.UUID;

public interface PostAttachmentRetentionPort {
    void retain(UUID postId);
}

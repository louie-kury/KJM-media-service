package com.louiekury.media.upload.application.port.in.command;

import java.util.UUID;

public interface RetainPostPhotosUseCase {
    void retain(UUID postId);
}

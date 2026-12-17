package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.upload.application.port.in.command.RetainPostPhotosUseCase;
import com.louiekury.media.upload.application.port.out.PostAttachmentRetentionPort;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RetainPostPhotosService implements RetainPostPhotosUseCase {
    private final PostAttachmentRetentionPort retention;

    public RetainPostPhotosService(PostAttachmentRetentionPort retention) {
        this.retention = retention;
    }

    @Override
    @Transactional
    public void retain(UUID postId) {
        retention.retain(postId);
    }
}

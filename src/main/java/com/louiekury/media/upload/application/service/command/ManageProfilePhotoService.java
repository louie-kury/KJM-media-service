package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.upload.application.port.in.command.ManageProfilePhotoUseCase;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class ManageProfilePhotoService implements ManageProfilePhotoUseCase {
    private final MediaAccessStorePort media;

    public ManageProfilePhotoService(MediaAccessStorePort media) {
        this.media = media;
    }

    @Override
    public UploadMediaResultDto attach(UUID accountId, UUID mediaId) {
        return media.attachProfile(mediaId, accountId);
    }
}

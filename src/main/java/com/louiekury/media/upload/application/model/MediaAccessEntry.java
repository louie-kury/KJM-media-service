package com.louiekury.media.upload.application.model;

import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import java.util.UUID;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public final class MediaAccessEntry {
    private final UploadMediaResultDto detail;
    private final UUID uploaderId;
    private final String objectKey;
    private final String targetType;
    private final UUID targetId;
    private final UUID attachmentId;

    public boolean isPetProfilePhotoOf(UUID petId) {
        return petId != null && petId.equals(targetId) && "PET".equals(targetType)
            && detail.getUsage() == MediaUsage.PET_PROFILE;
    }

    public boolean isProfilePhotoOf(UUID accountId) {
        return accountId != null && accountId.equals(uploaderId) && accountId.equals(targetId)
            && "PROFILE".equals(targetType) && detail.getUsage() == MediaUsage.MEMBER_PROFILE;
    }
}

package com.louiekury.media.upload.application.port.in.dto;

import java.util.UUID;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public final class PetProfilePhotoRequestDto {
    private final UUID petId;
    private final UUID mediaId;
    private final UUID ownerId;
}

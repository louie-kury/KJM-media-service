package com.louiekury.media.upload.application.port.out;

import java.util.UUID;

public interface GetPetMediaAccessPort {
    enum PetMediaAccess {
        ALLOWED,
        DENIED,
        UNAVAILABLE
    }

    PetMediaAccess getPetMediaAccess(UUID petId, UUID mediaId, UUID viewerId);
}

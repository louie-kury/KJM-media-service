package com.louiekury.media.storage.application.port.out;

import com.louiekury.media.storage.application.model.ObservedObject;
import java.util.Optional;

public interface GetMediaObjectMetadataPort {
    Optional<ObservedObject> getMediaObjectMetadata(String key);
}

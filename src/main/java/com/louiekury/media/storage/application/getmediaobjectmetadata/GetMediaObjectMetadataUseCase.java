package com.louiekury.media.storage.application.getmediaobjectmetadata;

import com.louiekury.media.storage.application.model.ObservedObject;
import java.util.Optional;

public interface GetMediaObjectMetadataUseCase {
    Optional<ObservedObject> getMediaObjectMetadata(String key);
}

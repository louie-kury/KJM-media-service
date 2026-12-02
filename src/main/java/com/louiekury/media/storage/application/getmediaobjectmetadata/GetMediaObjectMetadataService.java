package com.louiekury.media.storage.application.getmediaobjectmetadata;

import com.louiekury.media.storage.application.model.ObservedObject;
import com.louiekury.media.storage.application.port.out.GetMediaObjectMetadataPort;
import java.util.Optional;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class GetMediaObjectMetadataService implements GetMediaObjectMetadataUseCase {
    @NonNull
    private final GetMediaObjectMetadataPort port;

    @Override
    public Optional<ObservedObject> getMediaObjectMetadata(String key) {
        return port.getMediaObjectMetadata(key);
    }
}

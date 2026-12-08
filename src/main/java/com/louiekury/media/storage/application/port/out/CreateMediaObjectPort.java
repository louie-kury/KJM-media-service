package com.louiekury.media.storage.application.port.out;

import com.louiekury.media.shared.MediaType;
import java.nio.file.Path;

public interface CreateMediaObjectPort {
    default void createMediaObject(String key, Path file, MediaType type, long sizeBytes) {
        createMediaObject(key, file, type, sizeBytes, null);
    }

    void createMediaObject(String key, Path file, MediaType type, long sizeBytes, String checksumSha256);

    default void createMediaObject(
        String key,
        Path file,
        MediaType type,
        long sizeBytes,
        String checksumSha256,
        String publicationRequestSha256
    ) {
        createMediaObject(key, file, type, sizeBytes, checksumSha256);
    }
}

package com.louiekury.media.storage.application.port.out;

import com.louiekury.media.shared.MediaType;
import java.nio.file.Path;

public interface CreateMediaObjectPort {
    void createMediaObject(String key, Path file, MediaType type, long sizeBytes);
}

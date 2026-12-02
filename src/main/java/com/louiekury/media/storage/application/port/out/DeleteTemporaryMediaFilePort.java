package com.louiekury.media.storage.application.port.out;

import java.io.IOException;
import java.nio.file.Path;

public interface DeleteTemporaryMediaFilePort {
    void deleteTemporaryMediaFile(Path path) throws IOException;
}

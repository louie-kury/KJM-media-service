package com.louiekury.media.storage.application.port.out;

import java.io.IOException;
import java.nio.file.Path;

public interface CreateTemporaryMediaFilePort {
    Path createTemporaryMediaFile() throws IOException;
}

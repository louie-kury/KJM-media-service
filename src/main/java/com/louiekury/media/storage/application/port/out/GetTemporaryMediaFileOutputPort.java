package com.louiekury.media.storage.application.port.out;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;

public interface GetTemporaryMediaFileOutputPort {
    OutputStream getTemporaryMediaFileOutput(Path path) throws IOException;
}

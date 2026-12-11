package com.louiekury.media.storage.adapter.out.file;

import com.louiekury.media.storage.application.port.out.CreateTemporaryMediaFilePort;
import com.louiekury.media.storage.application.port.out.DeleteTemporaryMediaFilePort;
import com.louiekury.media.storage.application.port.out.GetTemporaryMediaFileOutputPort;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.stereotype.Component;

@Component
public class LocalTemporaryMediaFileAdapter
    implements
        CreateTemporaryMediaFilePort,
        GetTemporaryMediaFileOutputPort,
        DeleteTemporaryMediaFilePort {
    public Path createTemporaryMediaFile() throws IOException {
        return Files.createTempFile("media-", ".tmp");
    }

    public OutputStream getTemporaryMediaFileOutput(Path path) throws IOException {
        return Files.newOutputStream(path);
    }

    public void deleteTemporaryMediaFile(Path path) throws IOException {
        Files.deleteIfExists(path);
    }
}

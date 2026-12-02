package com.louiekury.media.storage.application.port.in.query;

import java.io.InputStream;

public interface GetMediaObjectUseCase {
    InputStream getMediaObject(String key);
}

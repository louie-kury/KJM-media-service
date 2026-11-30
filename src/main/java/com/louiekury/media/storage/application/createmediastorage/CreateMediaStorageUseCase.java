package com.louiekury.media.storage.application.createmediastorage;

import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.storage.application.model.StoredObject;
import com.louiekury.media.validation.application.model.ValidatedMedia;
import java.io.InputStream;
import java.util.function.Consumer;

public interface CreateMediaStorageUseCase {
    StoredObject createMediaStorage(MediaUsage usage, String filename, String contentType,
                                    InputStream input, String key);

    StoredObject createMediaStorage(MediaUsage usage, String filename, String contentType, InputStream input,
                                    String key, Consumer<ValidatedMedia> beforePut);
}

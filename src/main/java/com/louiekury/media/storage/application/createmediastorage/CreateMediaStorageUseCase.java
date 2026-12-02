package com.louiekury.media.storage.application.createmediastorage;

import java.util.function.Consumer;

public interface CreateMediaStorageUseCase {
    CreateMediaStorageResult createMediaStorage(CreateMediaStorageCommand command);

    CreateMediaStorageResult createMediaStorage(
        CreateMediaStorageCommand command,
        Consumer<CreateMediaStorageResult> beforePut
    );
}

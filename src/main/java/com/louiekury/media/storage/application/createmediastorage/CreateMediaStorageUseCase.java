package com.louiekury.media.storage.application.createmediastorage;

import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationResult;
import java.util.function.Consumer;

public interface CreateMediaStorageUseCase {
    CreateMediaStorageResult createMediaStorage(CreateMediaStorageCommand command);

    CreateMediaStorageResult createMediaStorage(
        CreateMediaStorageCommand command,
        Consumer<CreateMediaValidationResult> beforePut
    );
}

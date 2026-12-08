package com.louiekury.media.storage.application.createmediastorage;

import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageRequestDto;
import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageResultDto;
import java.util.function.Consumer;

public interface CreateMediaStorageUseCase {
    CreateMediaStorageResultDto createMediaStorage(CreateMediaStorageRequestDto command);

    CreateMediaStorageResultDto createMediaStorage(
        CreateMediaStorageRequestDto command,
        Consumer<CreateMediaStorageResultDto> beforePut
    );

    CreateMediaStorageResultDto createMediaStorageForPublication(
        CreateMediaStorageRequestDto command,
        Consumer<CreateMediaStorageResultDto> beforePut
    );

    CreateMediaStorageResultDto createMultipartMediaStorageForPublication(
        CreateMediaStorageRequestDto command,
        Consumer<CreateMediaStorageResultDto> beforePut
    );
}

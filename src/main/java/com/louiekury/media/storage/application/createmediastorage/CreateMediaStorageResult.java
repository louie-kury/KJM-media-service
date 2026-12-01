package com.louiekury.media.storage.application.createmediastorage;

import com.louiekury.media.shared.MediaType;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class CreateMediaStorageResult {
    private final String key;
    private final MediaType type;
    private final long sizeBytes;

    public static CreateMediaStorageResult of(String key, MediaType type, long sizeBytes) {
        return CreateMediaStorageResult.builder().key(key).type(type).sizeBytes(sizeBytes).build();
    }
}

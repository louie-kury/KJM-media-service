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
    private final String checksumSha256;

    public static CreateMediaStorageResult of(String key, MediaType type, long sizeBytes) {
        return of(key, type, sizeBytes, null);
    }

    public static CreateMediaStorageResult of(String key, MediaType type, long sizeBytes, String checksumSha256) {
        return builder().key(key).type(type).sizeBytes(sizeBytes).checksumSha256(checksumSha256).build();
    }
}

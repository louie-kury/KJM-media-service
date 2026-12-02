package com.louiekury.media.storage.application.port.in.dto;

import com.louiekury.media.shared.MediaType;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class CreateMediaStorageResultDto {
    private final String key;
    private final MediaType type;
    private final long sizeBytes;
    private final String checksumSha256;

    public static CreateMediaStorageResultDto of(String key, MediaType type, long sizeBytes) {
        return of(key, type, sizeBytes, null);
    }

    public static CreateMediaStorageResultDto of(String key, MediaType type, long sizeBytes, String checksumSha256) {
        return builder().key(key).type(type).sizeBytes(sizeBytes).checksumSha256(checksumSha256).build();
    }
}

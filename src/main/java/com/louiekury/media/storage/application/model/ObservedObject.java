package com.louiekury.media.storage.application.model;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class ObservedObject {
    private final String key;
    private final long sizeBytes;
    private final String contentType;
    private final String checksumSha256;
    private final String checksumType;

    public static ObservedObject of(
        String key,
        long sizeBytes,
        String contentType,
        String checksumSha256,
        String checksumType
    ) {
        return ObservedObject
            .builder()
            .key(key)
            .sizeBytes(sizeBytes)
            .contentType(contentType)
            .checksumSha256(checksumSha256)
            .checksumType(checksumType)
            .build();
    }
}

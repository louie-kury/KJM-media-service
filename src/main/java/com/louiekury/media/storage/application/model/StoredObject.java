package com.louiekury.media.storage.application.model;

import com.louiekury.media.shared.MediaType;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class StoredObject {
    private final String key;
    private final MediaType type;
    private final long size;

    public static StoredObject of(String key, MediaType type, long size) {
        return StoredObject.builder().key(key).type(type).size(size).build();
    }
}

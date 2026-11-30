package com.louiekury.media.validation.application.model;

import com.louiekury.media.shared.MediaType;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class ValidatedMedia {
    private final MediaType type;
    private final long size;

    public static ValidatedMedia of(MediaType type, long size) {
        return ValidatedMedia.builder().type(type).size(size).build();
    }
}

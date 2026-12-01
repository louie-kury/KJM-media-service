package com.louiekury.media.validation.application.createmediavalidation;

import com.louiekury.media.shared.MediaType;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class CreateMediaValidationResult {
    private final MediaType type;
    private final long sizeBytes;

    public static CreateMediaValidationResult of(MediaType type, long sizeBytes) {
        return CreateMediaValidationResult.builder().type(type).sizeBytes(sizeBytes).build();
    }
}

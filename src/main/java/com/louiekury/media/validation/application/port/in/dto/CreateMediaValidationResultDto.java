package com.louiekury.media.validation.application.port.in.dto;

import com.louiekury.media.shared.MediaType;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class CreateMediaValidationResultDto {
    private final MediaType type;
    private final long sizeBytes;

    public static CreateMediaValidationResultDto of(MediaType type, long sizeBytes) {
        return CreateMediaValidationResultDto.builder().type(type).sizeBytes(sizeBytes).build();
    }
}

package com.louiekury.media.validation.application.createmediavalidation;

import com.louiekury.media.shared.MediaUsage;
import java.io.InputStream;
import java.io.OutputStream;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class CreateMediaValidationCommand {
    private final MediaUsage usage;
    private final String fileName;
    private final String contentType;
    private final InputStream input;
    private final OutputStream stagedOutput;

    public static CreateMediaValidationCommand of(
        MediaUsage usage,
        String fileName,
        String contentType,
        InputStream input,
        OutputStream stagedOutput
    ) {
        return builder()
            .usage(usage)
            .fileName(fileName)
            .contentType(contentType)
            .input(input)
            .stagedOutput(stagedOutput)
            .build();
    }
}

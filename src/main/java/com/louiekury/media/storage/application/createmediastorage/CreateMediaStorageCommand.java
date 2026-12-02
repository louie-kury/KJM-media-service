package com.louiekury.media.storage.application.createmediastorage;

import com.louiekury.media.shared.MediaUsage;
import java.io.InputStream;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class CreateMediaStorageCommand {
    private final MediaUsage usage;
    private final String fileName;
    private final String contentType;
    private final InputStream input;
    private final String key;

    public static CreateMediaStorageCommand of(
        MediaUsage usage,
        String fileName,
        String contentType,
        InputStream input,
        String key
    ) {
        return builder().usage(usage).fileName(fileName).contentType(contentType).input(input).key(key).build();
    }
}

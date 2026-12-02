package com.louiekury.media.validation.application.port.out;

import com.louiekury.media.shared.MediaType;
import java.util.Optional;

public interface GetMediaContentTypePort {
    Optional<MediaType> getMediaContentType(byte[] prefix, int length);

    Mp4Scanner createMp4Scanner();

    interface Mp4Scanner {
        void accept(byte[] bytes, int length);

        boolean rejected();

        Optional<MediaType> result();
    }
}

package com.louiekury.media.validation.application.port.out;

import com.louiekury.media.shared.MediaType;

public interface GetMediaContentTypePort {
    MediaType getMediaContentType(byte[] prefix, int length);

    Mp4Scanner createMp4Scanner();

    interface Mp4Scanner {
        void accept(byte[] bytes, int length);
        boolean rejected();
        MediaType result();
    }
}

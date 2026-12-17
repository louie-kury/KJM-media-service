package com.louiekury.media.upload.application.port.out;

public interface PostAttachmentOperationPort {
    enum Outcome {
        NEW,
        SUCCESS,
        INVALID_UPLOAD_INPUT,
        MEDIA_IN_USE,
        NOT_FOUND,
        IDEMPOTENCY_CONFLICT
    }

    Outcome lock(String key, String request);

    void complete(String key, Outcome outcome);
}

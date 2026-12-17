package com.louiekury.media.upload.application.model;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public final class LockedMediaAccess {
    private final long id;
    private final MediaAccessEntry entry;
    private final boolean abandoned;
}

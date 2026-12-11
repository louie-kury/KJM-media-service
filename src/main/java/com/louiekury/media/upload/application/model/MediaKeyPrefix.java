package com.louiekury.media.upload.application.model;

public final class MediaKeyPrefix {
    private final String value;

    public MediaKeyPrefix(String prefix) {
        this.value = prefix.isEmpty() ? "" : prefix.replaceFirst("/+\\z", "") + "/";
    }

    public String getValue() {
        return value;
    }
}

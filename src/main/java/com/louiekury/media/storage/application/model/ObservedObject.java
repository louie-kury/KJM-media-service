package com.louiekury.media.storage.application.model;

public record ObservedObject(String key, long size, String contentType, String checksumSha256, String checksumType) {}

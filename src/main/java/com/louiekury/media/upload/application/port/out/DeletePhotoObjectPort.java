package com.louiekury.media.upload.application.port.out;

public interface DeletePhotoObjectPort {
    void deleteIfPresent(String objectKey);
}

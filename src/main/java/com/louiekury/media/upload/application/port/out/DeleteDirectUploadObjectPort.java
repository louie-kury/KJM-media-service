package com.louiekury.media.upload.application.port.out;

public interface DeleteDirectUploadObjectPort {
    void deleteIfPresent(String objectKey);
}

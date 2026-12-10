package com.louiekury.media.upload.application.port.out;

import java.time.Duration;

public interface PresignDirectUploadPort {
    String presignPut(String objectKey, long sizeBytes, Duration validity);
}

package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.domain.UploadJob;

public interface CreateUploadJobPort {
    void createUploadJob(UploadJob job);
}

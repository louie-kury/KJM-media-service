package com.louiekury.media.upload.application.createuploadjob;

import com.louiekury.media.upload.application.port.in.dto.CreateUploadJobRequestDto;

public interface CreateUploadJobUseCase {
    void createUploadJob(CreateUploadJobRequestDto command);
}

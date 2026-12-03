package com.louiekury.media.upload.application.port.in.command;

import com.louiekury.media.upload.application.port.in.dto.CreateUploadJobRequestDto;

public interface CreateUploadJobUseCase {
    void createUploadJob(CreateUploadJobRequestDto command);
}

package com.louiekury.media.upload.application.port.in.command;

import com.louiekury.media.upload.application.port.in.dto.CreatePreparedUploadRequestDto;
import com.louiekury.media.upload.application.port.in.dto.CreatePreparedUploadResultDto;

public interface CreatePreparedUploadUseCase {
    CreatePreparedUploadResultDto createPreparedUpload(CreatePreparedUploadRequestDto command);
}

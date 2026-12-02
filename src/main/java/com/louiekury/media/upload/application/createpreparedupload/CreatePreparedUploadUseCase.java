package com.louiekury.media.upload.application.createpreparedupload;

import com.louiekury.media.upload.application.port.in.dto.CreatePreparedUploadRequestDto;
import com.louiekury.media.upload.application.port.in.dto.CreatePreparedUploadResultDto;

public interface CreatePreparedUploadUseCase {
    CreatePreparedUploadResultDto createPreparedUpload(CreatePreparedUploadRequestDto command);
}

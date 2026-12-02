package com.louiekury.media.upload.application.uploadmedia;

import com.louiekury.media.upload.application.port.in.dto.UploadMediaRequestDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;

public interface UploadMediaUseCase {
    UploadMediaResultDto uploadMedia(UploadMediaRequestDto command);
}

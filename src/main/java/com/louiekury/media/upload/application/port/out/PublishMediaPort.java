package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import java.util.UUID;

public interface PublishMediaPort {
    UploadMediaResultDto publishCompletedUpload(UUID jobId);
}

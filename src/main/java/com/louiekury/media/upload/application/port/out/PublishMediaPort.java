package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.application.uploadmedia.UploadMediaResult;
import java.util.UUID;

public interface PublishMediaPort {
    UploadMediaResult publishCompletedUpload(UUID jobId);
}

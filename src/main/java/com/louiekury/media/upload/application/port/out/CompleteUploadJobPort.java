package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.domain.UploadJob;
import java.time.Instant;

public interface CompleteUploadJobPort {
    boolean completeUploadJob(UploadJob job, Instant completedAt);
}

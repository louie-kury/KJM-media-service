package com.louiekury.media.upload.application.completeuploadjob;

import com.louiekury.media.upload.domain.UploadJob;
import java.time.Instant;
import java.util.Optional;

public interface CompleteUploadJobUseCase {
    Optional<Instant> completeUploadJob(UploadJob job);
}

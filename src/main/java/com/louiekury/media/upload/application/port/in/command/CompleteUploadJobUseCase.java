package com.louiekury.media.upload.application.port.in.command;

import com.louiekury.media.upload.domain.UploadJob;
import java.time.Instant;
import java.util.Optional;

public interface CompleteUploadJobUseCase {
    Optional<Instant> completeUploadJob(UploadJob job);
}

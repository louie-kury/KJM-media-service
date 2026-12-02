package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.application.model.UploadJobCursor;
import com.louiekury.media.upload.application.model.UploadRecoveryCheckpoint;
import java.time.Instant;

public interface UploadRecoveryCheckpointPort {
    UploadRecoveryCheckpoint load();

    boolean save(UploadRecoveryCheckpoint expected, Instant cutoff, UploadJobCursor cursor);
}

package com.louiekury.media.upload.application.model;

import com.louiekury.media.upload.application.UploadJobValidator;
import java.time.Instant;
import lombok.Getter;

@Getter
public class UploadRecoveryCheckpoint {
    private final long version;
    private final Instant cutoff;
    private final UploadJobCursor cursor;

    public UploadRecoveryCheckpoint(long version, Instant cutoff, UploadJobCursor cursor) {
        if (version < 0) {
            throw new IllegalArgumentException("Checkpoint version must be nonnegative");
        }
        if (cutoff != null) {
            UploadJobValidator.validateTime(cutoff);
        }
        if (cursor != null && (cutoff == null || cursor.getUpdatedAt().isAfter(cutoff))) {
            throw new IllegalArgumentException("Checkpoint cursor requires a cutoff at or after the cursor time");
        }
        this.version = version;
        this.cutoff = cutoff;
        this.cursor = cursor;
    }
}

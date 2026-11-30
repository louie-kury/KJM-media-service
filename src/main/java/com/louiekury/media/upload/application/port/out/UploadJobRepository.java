package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.domain.UploadJob;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UploadJobRepository {
    void create(UploadJob job);
    Optional<UploadJob> findById(UUID jobId);
    List<UploadJob> findPreparedBefore(Instant cutoff, int limit, UploadJobCursor cursor);
}

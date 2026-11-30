package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.application.model.UploadJobCursor;
import com.louiekury.media.upload.domain.UploadJob;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface GetUploadJobPort {
    Optional<UploadJob> getUploadJob(UUID jobId);
    List<UploadJob> getPreparedUploadJobs(Instant cutoff, int limit, UploadJobCursor cursor);
}

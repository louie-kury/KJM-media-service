package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.application.port.in.dto.GetPreparedUploadJobsRequestDto;
import com.louiekury.media.upload.domain.UploadJob;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface GetUploadJobPort {
    Optional<UploadJob> getUploadJob(UUID jobId);

    List<UploadJob> getPreparedUploadJobs(GetPreparedUploadJobsRequestDto query);
}

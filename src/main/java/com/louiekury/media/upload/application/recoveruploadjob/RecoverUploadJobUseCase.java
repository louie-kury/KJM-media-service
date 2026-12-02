package com.louiekury.media.upload.application.recoveruploadjob;

import com.louiekury.media.upload.application.port.in.dto.GetPreparedUploadJobsRequestDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverPreparedUploadJobsResultDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverUploadJobResultDto;
import java.util.UUID;

public interface RecoverUploadJobUseCase {
    RecoverUploadJobResultDto recoverUploadJob(UUID jobId);

    RecoverPreparedUploadJobsResultDto recoverPreparedUploadJobs(GetPreparedUploadJobsRequestDto query);
}

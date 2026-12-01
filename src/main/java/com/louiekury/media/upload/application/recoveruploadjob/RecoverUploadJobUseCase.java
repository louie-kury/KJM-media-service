package com.louiekury.media.upload.application.recoveruploadjob;

import com.louiekury.media.upload.application.model.GetPreparedUploadJobsQuery;
import java.util.UUID;

public interface RecoverUploadJobUseCase {
    RecoverUploadJobResult recoverUploadJob(UUID jobId);

    RecoverPreparedUploadJobsResult recoverPreparedUploadJobs(GetPreparedUploadJobsQuery query);
}

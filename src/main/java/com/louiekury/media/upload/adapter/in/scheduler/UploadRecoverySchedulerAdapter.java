package com.louiekury.media.upload.adapter.in.scheduler;

import com.louiekury.media.upload.application.port.in.command.RecheckUploadJobsUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

public class UploadRecoverySchedulerAdapter {
    private static final Logger LOG = LoggerFactory.getLogger(UploadRecoverySchedulerAdapter.class);

    private final RecheckUploadJobsUseCase recheckUploadJobs;

    public UploadRecoverySchedulerAdapter(RecheckUploadJobsUseCase recheckUploadJobs) {
        this.recheckUploadJobs = recheckUploadJobs;
    }

    @Scheduled(fixedDelayString = "${media.upload-recovery.fixed-delay:1m}")
    public void recheckUploadJobs() {
        try {
            recheckUploadJobs.recheckUploadJobs();
        } catch (RuntimeException failure) {
            LOG.error("업로드 재검사 호출에 실패했습니다. failureType={}", failure.getClass().getSimpleName());
        }
    }
}

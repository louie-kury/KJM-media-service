package com.louiekury.media.upload.adapter.in.scheduler;

import com.louiekury.media.upload.application.port.in.command.CleanDirectUploadsUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;

@RequiredArgsConstructor
public class DirectUploadCleanupSchedulerAdapter {
    private final CleanDirectUploadsUseCase cleanup;

    @Scheduled(fixedDelayString = "${media.direct-upload.cleanup.fixed-delay}")
    public void cleanDirectUploads() {
        cleanup.cleanDirectUploads();
    }
}

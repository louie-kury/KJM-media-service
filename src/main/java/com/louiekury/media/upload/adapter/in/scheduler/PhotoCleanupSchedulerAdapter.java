package com.louiekury.media.upload.adapter.in.scheduler;

import com.louiekury.media.upload.application.port.in.command.CleanPhotosUseCase;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "media.photo-cleanup.enabled", havingValue = "true")
public class PhotoCleanupSchedulerAdapter {
    private final CleanPhotosUseCase cleanup;

    public PhotoCleanupSchedulerAdapter(CleanPhotosUseCase cleanup) {
        this.cleanup = cleanup;
    }

    @Scheduled(fixedDelayString = "${media.photo-cleanup.fixed-delay:60000}")
    public void cleanPhotos() {
        cleanup.clean();
    }
}

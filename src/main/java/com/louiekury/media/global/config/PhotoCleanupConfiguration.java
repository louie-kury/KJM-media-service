package com.louiekury.media.global.config;

import com.louiekury.media.upload.application.port.in.command.CleanPhotosUseCase;
import com.louiekury.media.upload.application.port.out.DeletePhotoObjectPort;
import com.louiekury.media.upload.application.service.command.CleanPhotosService;
import com.louiekury.media.upload.application.service.command.PhotoCleanupTransactions;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "media.photo-cleanup.enabled", havingValue = "true")
@EnableScheduling
public class PhotoCleanupConfiguration {
    @Bean
    CleanPhotosUseCase cleanPhotosUseCase(PhotoCleanupTransactions photos, DeletePhotoObjectPort objects, Clock clock) {
        return new CleanPhotosService(photos, objects, clock);
    }

    @Bean(destroyMethod = "close")
    S3Client photoCleanupS3Client(@Value("${media.s3.region}") String region) {
        return S3Client
            .builder()
            .region(Region.of(region))
            .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofSeconds(10)))
            .build();
    }
}

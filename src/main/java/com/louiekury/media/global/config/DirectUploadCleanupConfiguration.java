package com.louiekury.media.global.config;

import com.louiekury.media.upload.adapter.in.scheduler.DirectUploadCleanupSchedulerAdapter;
import com.louiekury.media.upload.adapter.out.client.S3DirectUploadCleanupAdapter;
import com.louiekury.media.upload.adapter.out.mysql.JdbcDirectUploadCleanupAdapter;
import com.louiekury.media.upload.application.port.in.command.CleanDirectUploadsUseCase;
import com.louiekury.media.upload.application.port.out.CleanupDirectUploadPort;
import com.louiekury.media.upload.application.port.out.DeleteDirectUploadObjectPort;
import com.louiekury.media.upload.application.service.command.CleanDirectUploadsService;
import java.time.Clock;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "media.direct-upload.cleanup.enabled", havingValue = "true")
@EnableScheduling
public class DirectUploadCleanupConfiguration {
    private static final Duration S3_CALL_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration MINIMUM_CLAIM_LEASE = S3_CALL_TIMEOUT.multipliedBy(2).plusSeconds(5);

    @Bean(destroyMethod = "close")
    S3Client directUploadCleanupClient(@Value("${media.s3.region}") String region) {
        return S3Client
            .builder()
            .region(Region.of(region))
            .overrideConfiguration(
                config -> config.apiCallTimeout(S3_CALL_TIMEOUT).retryStrategy(policy -> policy.maxAttempts(1))
            )
            .build();
    }

    @Bean
    DeleteDirectUploadObjectPort deleteDirectUploadObject(
        @Qualifier("directUploadCleanupClient") S3Client directUploadCleanupClient,
        @Value("${media.s3.bucket}") String bucket
    ) {
        return new S3DirectUploadCleanupAdapter(directUploadCleanupClient, bucket);
    }

    @Bean
    CleanupDirectUploadPort directUploadCleanupStore(DataSource database) {
        return new JdbcDirectUploadCleanupAdapter(database);
    }

    @Bean
    CleanDirectUploadsUseCase cleanDirectUploadsService(
        CleanupDirectUploadPort sessions,
        DeleteDirectUploadObjectPort objects,
        Clock clock,
        @Value("${media.direct-upload.cleanup.transfer-grace}") Duration grace,
        @Value("${media.direct-upload.cleanup.recheck-delay}") Duration recheck,
        @Value("${media.direct-upload.cleanup.claim-lease:5m}") Duration lease,
        @Value("${media.direct-upload.cleanup.batch-size:20}") int batchSize,
        @Value("${media.direct-upload.cleanup.recheck-batch-size:1}") int recheckBatchSize
    ) {
        if (lease.compareTo(MINIMUM_CLAIM_LEASE) < 0) {
            throw new IllegalArgumentException("cleanup claim lease must allow both S3 calls and a five-second margin");
        }
        return new CleanDirectUploadsService(
            sessions,
            objects,
            clock,
            grace,
            recheck,
            lease,
            batchSize,
            recheckBatchSize
        );
    }

    @Bean
    DirectUploadCleanupSchedulerAdapter directUploadCleanupScheduler(
        CleanDirectUploadsUseCase cleanup,
        @Value("${media.direct-upload.cleanup.fixed-delay}") Duration delay
    ) {
        if (delay.compareTo(Duration.ofMillis(1)) < 0) {
            throw new IllegalArgumentException("cleanup fixed-delay must be at least 1ms");
        }
        return new DirectUploadCleanupSchedulerAdapter(cleanup);
    }
}

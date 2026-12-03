package com.louiekury.media.global.config;

import com.louiekury.media.upload.adapter.in.scheduler.UploadRecoverySchedulerAdapter;
import com.louiekury.media.upload.adapter.out.mysql.UploadRecoveryCheckpointAdapter;
import com.louiekury.media.upload.adapter.out.mysql.UploadRecoveryObservationAdapter;
import com.louiekury.media.upload.adapter.out.mysql.mapper.UploadJobPersistenceMapper;
import com.louiekury.media.upload.adapter.out.mysql.mapper.UploadRecoveryCheckpointMapper;
import com.louiekury.media.upload.adapter.out.mysql.repository.UploadJobJpaRepository;
import com.louiekury.media.upload.adapter.out.mysql.repository.UploadRecoveryCheckpointRepository;
import com.louiekury.media.upload.application.port.in.command.RecheckUploadJobsUseCase;
import com.louiekury.media.upload.application.port.in.command.RecoverUploadJobUseCase;
import com.louiekury.media.upload.application.port.out.RecordUploadRecoveryObservationPort;
import com.louiekury.media.upload.application.port.out.UploadRecoveryCheckpointPort;
import com.louiekury.media.upload.application.service.command.RecheckUploadJobsService;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "media.upload-recovery.enabled", havingValue = "true")
@EnableScheduling
public class UploadRecoveryConfiguration {
    @Bean
    UploadRecoveryCheckpointPort uploadRecoveryCheckpoint(
        UploadRecoveryCheckpointRepository repository,
        UploadJobPersistenceMapper jobs
    ) {
        return new UploadRecoveryCheckpointAdapter(repository, new UploadRecoveryCheckpointMapper(jobs));
    }

    @Bean
    RecordUploadRecoveryObservationPort uploadRecoveryObservation(
        UploadJobJpaRepository repository,
        UploadJobPersistenceMapper jobs
    ) {
        return new UploadRecoveryObservationAdapter(repository, jobs);
    }

    @Bean
    RecheckUploadJobsUseCase recheckUploadJobsService(
        RecoverUploadJobUseCase recovery,
        UploadRecoveryCheckpointPort checkpoints,
        RecordUploadRecoveryObservationPort observations,
        @Value("${media.upload-recovery.grace-period:1m}") String gracePeriod,
        @Value("${media.upload-recovery.page-size:20}") int pageSize
    ) {
        return new RecheckUploadJobsService(
            recovery,
            checkpoints,
            observations,
            Clock.systemUTC(),
            DurationStyle.detectAndParse(gracePeriod),
            pageSize
        );
    }

    @Bean
    UploadRecoverySchedulerAdapter uploadRecoveryScheduler(
        RecheckUploadJobsUseCase recheckUploadJobs,
        @Value("${media.upload-recovery.fixed-delay:1m}") String fixedDelay
    ) {
        if (DurationStyle.detectAndParse(fixedDelay).compareTo(Duration.ofMillis(1)) < 0) {
            throw new IllegalArgumentException("Upload recovery fixed-delay must be at least 1ms");
        }
        return new UploadRecoverySchedulerAdapter(recheckUploadJobs);
    }
}

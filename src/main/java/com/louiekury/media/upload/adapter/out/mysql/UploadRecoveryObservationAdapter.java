package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.upload.adapter.out.persistence.UploadJobJpaRepository;
import com.louiekury.media.upload.adapter.out.persistence.UploadJobPersistenceMapper;
import com.louiekury.media.upload.application.port.in.dto.RecoverUploadJobResultDto.Status;
import com.louiekury.media.upload.application.port.out.RecordUploadRecoveryObservationPort;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public class UploadRecoveryObservationAdapter implements RecordUploadRecoveryObservationPort {
    private final UploadJobJpaRepository repository;
    private final UploadJobPersistenceMapper jobs;

    public UploadRecoveryObservationAdapter(UploadJobJpaRepository repository, UploadJobPersistenceMapper jobs) {
        this.repository = repository;
        this.jobs = jobs;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(UUID jobId, Status status, Instant observedAt) {
        LocalDateTime utcObservedAt = LocalDateTime.ofInstant(observedAt, ZoneOffset.UTC);
        repository.updateRecoveryObservation(jobs.toBytes(jobId), status.name(), utcObservedAt);
    }
}

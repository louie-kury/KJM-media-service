package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.upload.adapter.out.mysql.mapper.UploadJobPersistenceMapper;
import com.louiekury.media.upload.adapter.out.mysql.repository.UploadJobJpaRepository;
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

    // 관찰 저장의 롤백이 복구나 검사 위치 저장에 영향을 주지 않도록 트랜잭션을 분리한다.
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(UUID jobId, Status status, Instant observedAt) {
        LocalDateTime utcObservedAt = LocalDateTime.ofInstant(observedAt, ZoneOffset.UTC);
        repository.updateRecoveryObservation(jobs.toBytes(jobId), status.name(), utcObservedAt);
    }
}

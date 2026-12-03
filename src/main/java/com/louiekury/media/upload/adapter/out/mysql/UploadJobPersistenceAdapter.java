package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.adapter.out.mysql.entity.UploadJobJpaEntity;
import com.louiekury.media.upload.adapter.out.mysql.mapper.UploadJobPersistenceMapper;
import com.louiekury.media.upload.adapter.out.mysql.repository.UploadJobJpaRepository;
import com.louiekury.media.upload.application.model.UploadJobCursor;
import com.louiekury.media.upload.application.port.in.dto.GetPreparedUploadJobsRequestDto;
import com.louiekury.media.upload.application.port.out.CompleteUploadJobPort;
import com.louiekury.media.upload.application.port.out.CreateUploadJobPort;
import com.louiekury.media.upload.application.port.out.GetUploadJobPort;
import com.louiekury.media.upload.application.port.out.UploadRequestPort;
import com.louiekury.media.upload.domain.UploadJob;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@RequiredArgsConstructor
public class UploadJobPersistenceAdapter
    implements
        CreateUploadJobPort,
        GetUploadJobPort,
        CompleteUploadJobPort,
        UploadRequestPort {
    @NonNull
    private final UploadJobJpaRepository repository;
    @NonNull
    private final UploadJobPersistenceMapper mapper;

    @Override
    public void createUploadJob(UploadJob job) {
        UploadJobJpaEntity entity = mapper.toEntity(Objects.requireNonNull(job));
        if (job.getIdempotencyKey() != null) {
            reserveRequest(job, entity);
            return;
        }
        // Keep the insert failure before the transaction manager can replace it with a rollback failure.
        var insertFailure = new AtomicReference<BusinessException>();
        try {
            repository.insert(entity, insertFailure::set);
        } catch (RuntimeException error) {
            throw UploadJobWriteFailure.atTransactionBoundary(error, insertFailure.get());
        }
    }

    private void reserveRequest(UploadJob job, UploadJobJpaEntity entity) {
        try {
            repository.reserveRequest(entity);
        } catch (RuntimeException failure) {
            throw UploadJobWriteFailure.atTransactionBoundary(failure, null);
        }
        // Read the committed winner. Affected-row counts depend on Connector/J settings.
        UploadJob stored = findUploadJobByRequest(job.getUploaderId(), job.getIdempotencyKey())
            .orElseThrow(() -> new BusinessException(ErrorCode.STORAGE_UNAVAILABLE));
        if (!job.equals(stored)) {
            throw new BusinessException(ErrorCode.UPLOAD_REQUEST_KEY_EXISTS);
        }
    }

    @Override
    public boolean completeUploadJob(UploadJob job, Instant completedAt) {
        UploadJobJpaEntity expected = mapper.toEntity(Objects.requireNonNull(job));
        LocalDateTime completionTime = LocalDateTime.ofInstant(completedAt, ZoneOffset.UTC);
        var updateFailure = new AtomicReference<BusinessException>();
        try {
            return repository.complete(expected, completionTime, updateFailure::set) == 1;
        } catch (RuntimeException error) {
            throw UploadJobWriteFailure.atTransactionBoundary(error, updateFailure.get());
        }
    }

    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Optional<UploadJob> getUploadJob(UUID jobId) {
        return repository.findById(mapper.toBytes(Objects.requireNonNull(jobId))).map(mapper::toDomain);
    }

    @Override
    public Optional<UploadJob> findUploadJobByRequest(UUID uploaderId, String idempotencyKey) {
        try {
            return repository
                .findByUploaderIdAndIdempotencyKey(
                    mapper.toBytes(uploaderId),
                    idempotencyKey.getBytes(StandardCharsets.US_ASCII)
                )
                .map(mapper::toDomain);
        } catch (DataAccessException | TransactionException failure) {
            throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, failure);
        }
    }

    @Override
    public void recordStorageRejection(UUID jobId) {
        try {
            repository.markStorageRejected(mapper.toBytes(jobId));
        } catch (DataAccessException | TransactionException failure) {
            throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, failure);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<UploadJob> getPreparedUploadJobs(GetPreparedUploadJobsRequestDto query) {
        Objects.requireNonNull(query, "query");
        LocalDateTime cutoffTime = LocalDateTime.ofInstant(query.getCutoff(), ZoneOffset.UTC);
        UploadJobCursor cursor = query.getCursor();
        var page = PageRequest.of(0, query.getLimit());
        List<UploadJobJpaEntity> jobs = cursor == null
            ? repository.getPreparedBefore(cutoffTime, page)
            : repository
                .getPreparedAfter(
                    cutoffTime,
                    LocalDateTime.ofInstant(cursor.getUpdatedAt(), ZoneOffset.UTC),
                    mapper.toBytes(cursor.getJobId()),
                    page
                );
        return jobs.stream().map(mapper::toDomain).toList();
    }
}

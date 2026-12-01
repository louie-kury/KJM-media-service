package com.louiekury.media.upload.adapter.out.persistence;

import com.louiekury.media.upload.application.model.GetPreparedUploadJobsQuery;
import com.louiekury.media.upload.application.model.UploadJobCursor;
import com.louiekury.media.upload.application.port.out.CreateUploadJobPort;
import com.louiekury.media.upload.application.port.out.GetUploadJobPort;
import com.louiekury.media.upload.domain.UploadJob;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Transactional;

@RequiredArgsConstructor
public class UploadJobPersistenceAdapter implements CreateUploadJobPort, GetUploadJobPort {
    @NonNull
    private final UploadJobJpaRepository repository;
    @NonNull
    private final UploadJobPersistenceMapper mapper;

    @Override
    public void createUploadJob(UploadJob job) {
        UploadJobJpaEntity entity = mapper.toEntity(Objects.requireNonNull(job));
        try {
            repository.insert(entity);
        } catch (TransactionException | DataAccessException error) {
            throw UploadJobWriteFailure.atTransactionBoundary(error);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UploadJob> getUploadJob(UUID jobId) {
        return repository.findById(mapper.toBytes(Objects.requireNonNull(jobId))).map(mapper::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UploadJob> getPreparedUploadJobs(GetPreparedUploadJobsQuery query) {
        Objects.requireNonNull(query, "query");
        LocalDateTime cutoffTime = LocalDateTime.ofInstant(query.getCutoff(), ZoneOffset.UTC);
        UploadJobCursor cursor = query.getCursor();
        var page = PageRequest.of(0, query.getLimit());
        List<UploadJobJpaEntity> jobs = cursor == null
                ? repository.getPreparedBefore(cutoffTime, page)
                : repository.getPreparedAfter(cutoffTime,
                        LocalDateTime.ofInstant(cursor.getUpdatedAt(), ZoneOffset.UTC),
                        mapper.toBytes(cursor.getJobId()), page);
        return jobs.stream().map(mapper::toDomain).toList();
    }
}

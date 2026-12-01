package com.louiekury.media.upload.adapter.out.persistence;

import com.louiekury.media.upload.application.UploadJobValidator;
import com.louiekury.media.upload.application.model.UploadJobCursor;
import com.louiekury.media.upload.application.port.out.CreateUploadJobPort;
import com.louiekury.media.upload.application.port.out.GetUploadJobPort;
import com.louiekury.media.upload.domain.UploadJob;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;

@RequiredArgsConstructor
public class UploadJobPersistenceAdapter implements CreateUploadJobPort, GetUploadJobPort {
    @NonNull
    private final UploadJobJpaRepository repository;
    @NonNull
    private final UploadJobPersistenceMapper mapper;

    @Override
    public void createUploadJob(UploadJob job) {
        repository.save(mapper.toEntity(Objects.requireNonNull(job)));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UploadJob> getUploadJob(UUID jobId) {
        return repository.findById(mapper.toBytes(Objects.requireNonNull(jobId))).map(mapper::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UploadJob> getPreparedUploadJobs(Instant cutoff, int limit, UploadJobCursor cursor) {
        Objects.requireNonNull(cutoff, "cutoff");
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit must be between 1 and 100");
        }
        Instant truncatedCutoff = cutoff.truncatedTo(ChronoUnit.MICROS);
        UploadJobValidator.validateTime(truncatedCutoff);
        LocalDateTime cutoffTime = LocalDateTime.ofInstant(truncatedCutoff, ZoneOffset.UTC);
        var page = PageRequest.of(0, limit);
        List<UploadJobJpaEntity> jobs = cursor == null
                ? repository.getPreparedBefore(cutoffTime, page)
                : repository.getPreparedAfter(cutoffTime,
                        LocalDateTime.ofInstant(cursor.getUpdatedAt(), ZoneOffset.UTC),
                        mapper.toBytes(cursor.getJobId()), page);
        return jobs.stream().map(mapper::toDomain).toList();
    }
}

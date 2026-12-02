package com.louiekury.media.upload.adapter.out.persistence;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.out.PublishMediaPort;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

@RequiredArgsConstructor
public class PublishedMediaPersistenceAdapter implements PublishMediaPort {
    @NonNull
    private final PublishedMediaJpaRepository repository;
    @NonNull
    private final UploadJobPersistenceMapper mapper;
    @NonNull
    private final Clock clock;

    @Override
    public UploadMediaResultDto publishCompletedUpload(UUID jobId) {
        byte[] jobIdBytes = mapper.toBytes(jobId);
        Optional<PublishedMediaJpaEntity> existing = retrieve(jobIdBytes);
        if (existing.isPresent()) {
            return toResult(existing.get());
        }

        RuntimeException writeFailure = null;
        try {
            LocalDateTime now = LocalDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
            repository.insertCompletedUpload(jobIdBytes, UUID.randomUUID().toString(), now);
        } catch (DataAccessException | TransactionException failure) {
            writeFailure = failure;
        }
        // A competing insert or a lost commit response can both leave the original row committed.
        Optional<PublishedMediaJpaEntity> published = retrieve(jobIdBytes);
        if (published.isEmpty()) {
            throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, writeFailure);
        }
        return toResult(published.get());
    }

    private Optional<PublishedMediaJpaEntity> retrieve(byte[] jobId) {
        try {
            return repository.findByUploadJobId(jobId);
        } catch (DataAccessException | TransactionException failure) {
            throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, failure);
        }
    }

    private static UploadMediaResultDto toResult(PublishedMediaJpaEntity entity) {
        return UploadMediaResultDto
            .of(
                UUID.fromString(entity.getUuid()),
                entity.getFileName(),
                entity.getContentType(),
                entity.getFileSizeBytes(),
                MediaUsage.valueOf(entity.getUsage()),
                entity.getCreatedAt().toInstant(ZoneOffset.UTC)
            );
    }
}

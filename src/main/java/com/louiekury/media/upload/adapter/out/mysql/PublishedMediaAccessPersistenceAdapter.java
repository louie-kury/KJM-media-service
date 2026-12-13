package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.adapter.out.mysql.repository.PublishedMediaAccessRow;
import com.louiekury.media.upload.adapter.out.mysql.repository.PublishedMediaJpaRepository;
import com.louiekury.media.upload.application.model.MediaAccessEntry;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class PublishedMediaAccessPersistenceAdapter implements MediaAccessStorePort {
    private final PublishedMediaJpaRepository repository;
    private final Clock clock;

    public PublishedMediaAccessPersistenceAdapter(PublishedMediaJpaRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Optional<MediaAccessEntry> find(UUID mediaId) {
        return repository
            .findAccessRow(mediaId.toString())
            .filter(row -> row.getAbandonedAt() == null)
            .map(PublishedMediaAccessPersistenceAdapter::toEntry);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void abandon(UUID mediaId, UUID uploaderId) {
        PublishedMediaAccessRow row = lockOwned(mediaId, uploaderId);
        if (row.getTargetType() != null) {
            throw new BusinessException(ErrorCode.MEDIA_IN_USE);
        }
        if (row.getAbandonedAt() == null) {
            repository.markAbandoned(row.getId(), now());
        }
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void attachPost(UUID mediaId, UUID uploaderId, UUID postId) {
        attach(mediaId, uploaderId, postId, "POST", MediaUsage.POST_ATTACHMENT);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UploadMediaResultDto attachProfile(UUID mediaId, UUID accountId) {
        return toEntry(attach(mediaId, accountId, accountId, "PROFILE", MediaUsage.MEMBER_PROFILE)).getDetail();
    }

    private PublishedMediaAccessRow attach(
        UUID mediaId,
        UUID uploaderId,
        UUID targetId,
        String targetType,
        MediaUsage usage
    ) {
        Objects.requireNonNull(targetId);
        PublishedMediaAccessRow row = lockOwned(mediaId, uploaderId);
        if (row.getAbandonedAt() != null || !usage.name().equals(row.getMediaUsage())) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        if (row.getTargetType() == null) {
            repository
                .insertAttachment(row.getId(), UUID.randomUUID().toString(), targetType, targetId.toString(), now());
        } else if (!targetType.equals(row.getTargetType()) || !targetId.toString().equals(row.getTargetId())) {
            throw new BusinessException(ErrorCode.MEDIA_IN_USE);
        }
        return row;
    }

    private PublishedMediaAccessRow lockOwned(UUID mediaId, UUID uploaderId) {
        String id = mediaId.toString();
        // Both writers lock the same parent before establishing their first consistent-read snapshot.
        repository.lockMediaId(id).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        return repository
            .findAccessRow(id)
            .filter(row -> uploaderId.toString().equals(row.getUploaderId()))
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
    }

    private static MediaAccessEntry toEntry(PublishedMediaAccessRow row) {
        UploadMediaResultDto detail = UploadMediaResultDto
            .of(
                UUID.fromString(row.getPublicId()),
                row.getFileName(),
                row.getContentType(),
                row.getFileSize(),
                MediaUsage.valueOf(row.getMediaUsage()),
                row.getCreatedAt().toInstant(ZoneOffset.UTC)
            );
        return new MediaAccessEntry(
            detail,
            UUID.fromString(row.getUploaderId()),
            row.getObjectKey(),
            row.getTargetType(),
            row.getTargetId() == null ? null : UUID.fromString(row.getTargetId())
        );
    }
}

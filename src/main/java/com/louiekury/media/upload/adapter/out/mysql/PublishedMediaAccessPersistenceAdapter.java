package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.adapter.out.mysql.repository.PublishedMediaAccessRow;
import com.louiekury.media.upload.adapter.out.mysql.repository.PublishedMediaJpaRepository;
import com.louiekury.media.upload.application.model.MediaAccessEntry;
import com.louiekury.media.upload.application.model.PostAttachmentState;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import com.louiekury.media.upload.application.port.out.PetProfilePhotoStorePort;
import com.louiekury.media.upload.application.port.out.SyncPostAttachmentsPort;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class PublishedMediaAccessPersistenceAdapter
    implements
        MediaAccessStorePort,
        PetProfilePhotoStorePort,
        SyncPostAttachmentsPort {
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
        repository.lockPostAttachments(postId.toString());
        attach(mediaId, uploaderId, postId, "POST", MediaUsage.POST_ATTACHMENT);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UploadMediaResultDto attachProfile(UUID mediaId, UUID accountId) {
        return toEntry(attach(mediaId, accountId, accountId, "PROFILE", MediaUsage.MEMBER_PROFILE)).getDetail();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UploadMediaResultDto attachPetPhoto(UUID mediaId, UUID ownerId, UUID petId) {
        return toEntry(attach(mediaId, ownerId, petId, "PET", MediaUsage.PET_PROFILE)).getDetail();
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
            if ("POST".equals(targetType)) {
                addPostAttachment(targetId, row.getId(), repository.nextPostAttachmentOrder(targetId.toString()));
            } else {
                repository
                    .insertAttachment(
                        row.getId(),
                        UUID.randomUUID().toString(),
                        targetType,
                        targetId.toString(),
                        now()
                    );
            }
        } else if (!targetType.equals(row.getTargetType()) || !targetId.toString().equals(row.getTargetId())) {
            throw new BusinessException(ErrorCode.MEDIA_IN_USE);
        }
        return row;
    }

    @Override
    public List<UUID> lockPostAttachments(UUID postId) {
        String postUuid = postId.toString();
        repository.lockPostAttachments(postUuid);
        return repository.findCurrentPostAttachmentIds(postUuid).stream().map(UUID::fromString).toList();
    }

    @Override
    public Optional<PostAttachmentState> lockMedia(UUID mediaId) {
        return repository
            .lockMediaId(mediaId.toString())
            .flatMap(repository::findLockedPostAttachmentMedia)
            .map(
                row -> new PostAttachmentState(
                    row.getId(),
                    UUID.fromString(row.getUploaderId()),
                    row.getAbandonedAt() == null && row.getDeletedAt() == null,
                    MediaUsage.POST_ATTACHMENT.name().equals(row.getMediaUsage()) ? MediaUsage.POST_ATTACHMENT : null,
                    row.getTargetType(),
                    row.getTargetId() == null ? null : UUID.fromString(row.getTargetId()),
                    row.getSortOrder()
                )
            );
    }

    @Override
    public void retirePostAttachment(UUID postId, long mediaId) {
        repository.deletePostAttachment(postId.toString(), mediaId);
        // Keep the original while retention and safe deletion eligibility are unknown.
        repository.markAbandoned(mediaId, now());
    }

    @Override
    public void addPostAttachment(UUID postId, long mediaId, long sortOrder) {
        repository.insertPostAttachment(mediaId, UUID.randomUUID().toString(), postId.toString(), sortOrder, now());
    }

    @Override
    public void reorderPostAttachment(UUID postId, long mediaId, long sortOrder) {
        repository.reorderPostAttachment(postId.toString(), mediaId, sortOrder);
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

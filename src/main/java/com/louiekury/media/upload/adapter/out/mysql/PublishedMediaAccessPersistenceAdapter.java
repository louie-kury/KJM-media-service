package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.adapter.out.mysql.repository.PhotoCleanupJpaRepository;
import com.louiekury.media.upload.adapter.out.mysql.repository.PostAttachmentLockJpaRepository;
import com.louiekury.media.upload.adapter.out.mysql.repository.PublishedMediaAccessRow;
import com.louiekury.media.upload.adapter.out.mysql.repository.PublishedMediaJpaRepository;
import com.louiekury.media.upload.application.model.LockedMediaAccess;
import com.louiekury.media.upload.application.model.MediaAccessEntry;
import com.louiekury.media.upload.application.model.PostAttachmentState;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import com.louiekury.media.upload.application.port.out.PostAttachmentRetentionPort;
import com.louiekury.media.upload.application.port.out.SyncPostAttachmentsPort;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class PublishedMediaAccessPersistenceAdapter
    implements
        MediaAccessStorePort,
        PostAttachmentRetentionPort,
        SyncPostAttachmentsPort {
    private final PublishedMediaJpaRepository repository;
    private final PostAttachmentLockJpaRepository postLocks;
    private final PhotoCleanupJpaRepository cleanup;
    private final Clock clock;

    public PublishedMediaAccessPersistenceAdapter(
        PublishedMediaJpaRepository repository,
        PostAttachmentLockJpaRepository postLocks,
        PhotoCleanupJpaRepository cleanup,
        Clock clock
    ) {
        this.repository = repository;
        this.postLocks = postLocks;
        this.cleanup = cleanup;
        this.clock = clock;
    }

    @Override
    public Optional<MediaAccessEntry> find(UUID mediaId) {
        return repository
            .findAccessRow(mediaId.toString())
            .filter(row -> row.getAbandonedAt() == null)
            .map(PublishedMediaAccessPersistenceAdapter::toEntry);
    }

    @Override
    public Optional<LockedMediaAccess> lockAccess(UUID mediaId) {
        String id = mediaId.toString();
        // Lock the parent before the first consistent read so competing writers observe committed attachments.
        return repository
            .lockMediaId(id)
            .flatMap(lockedId -> repository.findAccessRow(id))
            .map(row -> new LockedMediaAccess(row.getId(), toEntry(row), row.getAbandonedAt() != null));
    }

    @Override
    public void markAbandoned(long id) {
        LocalDateTime abandonedAt = now();
        repository.markAbandoned(id, abandonedAt);
        cleanup.recordExplicitPhotoAbandon(id, abandonedAt);
    }

    @Override
    public void appendPostPhoto(UUID postId, long id) {
        addPostAttachment(postId, id, repository.nextPostAttachmentOrder(postId.toString()));
    }

    @Override
    public void markMemberReuse(long id) {
        repository.markMemberReuse(id);
    }

    @Override
    public void recordMemberRelease(UUID accountId, UUID attachmentId, Instant releasedAt) {
        cleanup
            .recordMemberRelease(
                accountId.toString(),
                attachmentId.toString(),
                LocalDateTime.ofInstant(releasedAt.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC)
            );
    }

    @Override
    public UUID insertProfilePhoto(long id, String targetType, UUID targetId) {
        UUID attachmentId = UUID.randomUUID();
        repository.insertAttachment(id, attachmentId.toString(), targetType, targetId.toString(), now());
        return attachmentId;
    }

    @Override
    public boolean lockAndCheckRetained(UUID postId) {
        String postUuid = postId.toString();
        postLocks.lockPostAttachments(postUuid);
        return postLocks.readPostAttachmentRetained(postUuid).intValue() != 0;
    }

    @Override
    public List<UUID> currentPostAttachments(UUID postId) {
        return repository.findCurrentPostAttachmentIds(postId.toString()).stream().map(UUID::fromString).toList();
    }

    @Override
    public void retain(UUID postId) {
        String postUuid = postId.toString();
        postLocks.lockPostAttachments(postUuid);
        postLocks.retainPostAttachments(postUuid);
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
    public void retirePostAttachment(UUID postId, long mediaId, boolean keyed) {
        String postUuid = postId.toString();
        LocalDateTime releasedAt = now();
        cleanup.recordPostPhotoRelease(postUuid, mediaId, releasedAt, keyed ? "POST_RELEASE_KEYED" : "POST_RELEASE");
        repository.deletePostAttachment(postUuid, mediaId);
        repository.markAbandoned(mediaId, releasedAt);
    }

    @Override
    public void addPostAttachment(UUID postId, long mediaId, long sortOrder) {
        repository.insertPostAttachment(mediaId, UUID.randomUUID().toString(), postId.toString(), sortOrder, now());
    }

    @Override
    public void reorderPostAttachment(UUID postId, long mediaId, long sortOrder) {
        repository.reorderPostAttachment(postId.toString(), mediaId, sortOrder);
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
            row.getTargetId() == null ? null : UUID.fromString(row.getTargetId()),
            row.getAttachmentId() == null ? null : UUID.fromString(row.getAttachmentId())
        );
    }
}

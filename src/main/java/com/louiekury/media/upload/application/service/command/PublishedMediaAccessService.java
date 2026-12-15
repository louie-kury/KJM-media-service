package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.application.model.LockedMediaAccess;
import com.louiekury.media.upload.application.model.MediaAccessEntry;
import com.louiekury.media.upload.application.port.in.command.AbandonMediaUseCase;
import com.louiekury.media.upload.application.port.in.command.AttachPetProfilePhotoUseCase;
import com.louiekury.media.upload.application.port.in.command.AttachPostMediaUseCase;
import com.louiekury.media.upload.application.port.in.command.ManageProfilePhotoUseCase;
import com.louiekury.media.upload.application.port.in.dto.PetProfilePhotoRequestDto;
import com.louiekury.media.upload.application.port.in.dto.ProfilePhotoAttachmentResultDto;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import com.louiekury.media.upload.application.port.out.SyncPostAttachmentsPort;
import com.louiekury.media.upload.application.service.MediaAccess;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PublishedMediaAccessService
    implements
        MediaAccess,
        AbandonMediaUseCase,
        AttachPostMediaUseCase,
        ManageProfilePhotoUseCase,
        AttachPetProfilePhotoUseCase {
    private final MediaAccessStorePort media;
    private final SyncPostAttachmentsPort posts;

    public PublishedMediaAccessService(MediaAccessStorePort media, SyncPostAttachmentsPort posts) {
        this.media = media;
        this.posts = posts;
    }

    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Optional<MediaAccessEntry> find(UUID mediaId) {
        return media.find(mediaId);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void abandonMedia(UUID mediaId, UUID uploaderId) {
        LockedMediaAccess state = lockOwned(mediaId, uploaderId);
        if (state.getEntry().getTargetType() != null) {
            throw new BusinessException(ErrorCode.MEDIA_IN_USE);
        }
        if (!state.isAbandoned()) {
            media.markAbandoned(state.getId());
        }
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void attachPostMedia(UUID postId, UUID mediaId, UUID uploaderId) {
        if (posts.lockAndCheckRetained(postId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        LockedMediaAccess state = requireAttachable(mediaId, uploaderId, postId, "POST", MediaUsage.POST_ATTACHMENT);
        if (state.getEntry().getTargetType() == null) {
            media.appendPostPhoto(postId, state.getId());
        }
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ProfilePhotoAttachmentResultDto attach(UUID accountId, UUID mediaId) {
        return attachPhoto(mediaId, accountId, accountId, "PROFILE", MediaUsage.MEMBER_PROFILE);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ProfilePhotoAttachmentResultDto attach(PetProfilePhotoRequestDto request) {
        return attachPhoto(
            request.getMediaId(),
            request.getOwnerId(),
            request.getPetId(),
            "PET",
            MediaUsage.PET_PROFILE
        );
    }

    private ProfilePhotoAttachmentResultDto attachPhoto(
        UUID mediaId,
        UUID ownerId,
        UUID targetId,
        String type,
        MediaUsage usage
    ) {
        LockedMediaAccess state = requireAttachable(mediaId, ownerId, targetId, type, usage);
        MediaAccessEntry entry = state.getEntry();
        UUID attachmentId = entry.getTargetType() == null
            ? media.insertProfilePhoto(state.getId(), type, targetId)
            : entry.getAttachmentId();
        return new ProfilePhotoAttachmentResultDto(entry.getDetail(), attachmentId);
    }

    private LockedMediaAccess requireAttachable(
        UUID mediaId,
        UUID uploaderId,
        UUID targetId,
        String type,
        MediaUsage usage
    ) {
        Objects.requireNonNull(targetId);
        LockedMediaAccess state = lockOwned(mediaId, uploaderId);
        MediaAccessEntry entry = state.getEntry();
        if (state.isAbandoned() || entry.getDetail().getUsage() != usage) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        if (entry.getTargetType() != null
            && (!type.equals(entry.getTargetType()) || !targetId.equals(entry.getTargetId()))) {
            throw new BusinessException(ErrorCode.MEDIA_IN_USE);
        }
        return state;
    }

    private LockedMediaAccess lockOwned(UUID mediaId, UUID uploaderId) {
        return media
            .lockAccess(mediaId)
            .filter(state -> state.getEntry().getUploaderId().equals(uploaderId))
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }
}

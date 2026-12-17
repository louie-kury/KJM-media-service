package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.application.UploadJobValidator;
import com.louiekury.media.upload.application.model.PostAttachmentState;
import com.louiekury.media.upload.application.port.in.command.AttachPostMediaUseCase;
import com.louiekury.media.upload.application.port.in.command.PostAttachmentOperationUseCase;
import com.louiekury.media.upload.application.port.in.dto.SyncPostAttachmentsRequestDto;
import com.louiekury.media.upload.application.port.out.PostAttachmentOperationPort;
import com.louiekury.media.upload.application.port.out.PostAttachmentOperationPort.Outcome;
import com.louiekury.media.upload.application.port.out.PostAttachmentRetentionPort;
import com.louiekury.media.upload.application.port.out.SyncPostAttachmentsPort;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ApplyPostAttachmentListService
    implements
        ApplyPostAttachmentList,
        AttachPostMediaUseCase,
        PostAttachmentOperationUseCase {
    private final SyncPostAttachmentsPort attachments;
    private final PostAttachmentOperationPort operations;
    private final PostAttachmentRetentionPort retention;

    public ApplyPostAttachmentListService(
        SyncPostAttachmentsPort attachments,
        PostAttachmentOperationPort operations,
        PostAttachmentRetentionPort retention
    ) {
        this.attachments = attachments;
        this.operations = operations;
        this.retention = retention;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = RejectedOperation.class)
    public void link(String key, UUID postId, UUID mediaId, UUID uploaderId) {
        execute(key, "LINK:" + postId + ":" + uploaderId + ":" + mediaId, () -> append(postId, mediaId, uploaderId));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = RejectedOperation.class)
    public void replace(String key, SyncPostAttachmentsRequestDto request) {
        String identity = "REPLACE:" + request.getPostId() + ":" + request.getUploaderId() + ":"
            + request.getMediaIds();
        execute(key, identity, () -> replaceList(request, SyncPostAttachmentsService.validate(request), true));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = RejectedOperation.class)
    public void retain(String key, UUID postId) {
        execute(key, "RETAIN:" + postId, () -> retention.retain(postId));
    }

    private void execute(String key, String identity, Runnable operation) {
        UploadJobValidator.validateIdempotencyKey(key);
        Outcome previous = operations.lock(key, identity);
        if (previous == Outcome.SUCCESS) {
            return;
        }
        if (previous != Outcome.NEW) {
            throw new BusinessException(ErrorCode.valueOf(previous.name()));
        }
        try {
            operation.run();
        } catch (BusinessException rejected) {
            // Only pre-write validation failures are durable. All persistence failures roll back the key too.
            ErrorCode code = rejected.getErrorCode();
            if (code != ErrorCode.INVALID_UPLOAD_INPUT && code != ErrorCode.NOT_FOUND
                && code != ErrorCode.MEDIA_IN_USE) {
                throw rejected;
            }
            operations.complete(key, Outcome.valueOf(code.name()));
            throw new RejectedOperation(code);
        }
        operations.complete(key, Outcome.SUCCESS);
    }

    private static final class RejectedOperation extends BusinessException {
        private RejectedOperation(ErrorCode code) {
            super(code);
        }
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void attachPostMedia(UUID postId, UUID mediaId, UUID uploaderId) {
        append(postId, mediaId, uploaderId);
    }

    private void append(UUID postId, UUID mediaId, UUID uploaderId) {
        if (attachments.lockAndCheckRetained(postId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        PostAttachmentState state = requireOwned(mediaId, uploaderId);
        requireAttachable(postId, state);
        if (state.getTargetId() == null) {
            if (attachments.currentPostAttachments(postId).size() >= SyncPostAttachmentsRequestDto.MAX_ATTACHMENTS) {
                throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
            }
            attachments.appendPostPhoto(postId, state.getId());
        }
    }

    @Override
    @Transactional
    public void apply(SyncPostAttachmentsRequestDto request, Set<UUID> requestedIds) {
        replaceList(request, requestedIds, false);
    }

    private void replaceList(SyncPostAttachmentsRequestDto request, Set<UUID> requestedIds, boolean keyed) {
        List<UUID> requested = request.getMediaIds();
        UUID postId = request.getPostId();
        if (attachments.lockAndCheckRetained(postId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        List<UUID> current = attachments.currentPostAttachments(postId);
        Map<UUID, PostAttachmentState> states = loadOwnedMedia(current, requestedIds, request.getUploaderId());
        requested.forEach(mediaId -> requireAttachable(postId, states.get(mediaId)));
        if (current.equals(requested)) {
            return;
        }

        for (UUID mediaId : current) {
            if (!requestedIds.contains(mediaId)) {
                attachments.retirePostAttachment(postId, states.get(mediaId).getId(), keyed);
            }
        }
        for (int index = 0; index < requested.size(); index++) {
            PostAttachmentState state = states.get(requested.get(index));
            long sortOrder = index + 1L;
            if (state.getTargetId() == null) {
                attachments.addPostAttachment(postId, state.getId(), sortOrder);
            } else if (!Long.valueOf(sortOrder).equals(state.getSortOrder())) {
                attachments.reorderPostAttachment(postId, state.getId(), sortOrder);
            }
        }
    }

    private Map<UUID, PostAttachmentState> loadOwnedMedia(List<UUID> current, Set<UUID> requested, UUID uploaderId) {
        Set<UUID> ids = new TreeSet<>(current);
        ids.addAll(requested);
        Map<UUID, PostAttachmentState> states = new HashMap<>();
        for (UUID mediaId : ids) {
            states.put(mediaId, requireOwned(mediaId, uploaderId));
        }
        return states;
    }

    private PostAttachmentState requireOwned(UUID mediaId, UUID uploaderId) {
        return attachments
            .lockMedia(mediaId)
            .filter(candidate -> uploaderId.equals(candidate.getUploaderId()))
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    private static void requireAttachable(UUID postId, PostAttachmentState state) {
        if (!state.isAvailable() || state.getUsage() != MediaUsage.POST_ATTACHMENT) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        if (state.getTargetType() != null
            && (!"POST".equals(state.getTargetType()) || !postId.equals(state.getTargetId()))) {
            throw new BusinessException(ErrorCode.MEDIA_IN_USE);
        }
    }
}

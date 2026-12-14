package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.application.model.PostAttachmentState;
import com.louiekury.media.upload.application.port.in.command.SyncPostAttachmentsUseCase;
import com.louiekury.media.upload.application.port.in.dto.SyncPostAttachmentsRequestDto;
import com.louiekury.media.upload.application.port.out.SyncPostAttachmentsPort;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SyncPostAttachmentsService implements SyncPostAttachmentsUseCase {
    private final SyncPostAttachmentsPort attachments;
    private final TransactionTemplate transactionTemplate;

    public SyncPostAttachmentsService(SyncPostAttachmentsPort attachments, TransactionTemplate transactionTemplate) {
        this.attachments = attachments;
        this.transactionTemplate = transactionTemplate;
    }

    @Override
    public void sync(SyncPostAttachmentsRequestDto request) {
        List<UUID> requested = request.getMediaIds();
        if (request.getPostId() == null || request.getUploaderId() == null || requested == null
            || requested.size() > SyncPostAttachmentsRequestDto.MAX_ATTACHMENTS
            || requested.stream().anyMatch(Objects::isNull)) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
        }
        Set<UUID> requestedIds = new HashSet<>(requested);
        if (requestedIds.size() != requested.size()) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
        }

        transactionTemplate.executeWithoutResult(status -> syncValidatedAttachments(request, requestedIds));
    }

    private void syncValidatedAttachments(SyncPostAttachmentsRequestDto request, Set<UUID> requestedIds) {
        List<UUID> requested = request.getMediaIds();
        UUID postId = request.getPostId();
        List<UUID> current = attachments.lockPostAttachments(postId);
        Map<UUID, PostAttachmentState> states = loadOwnedMedia(current, requestedIds, request.getUploaderId());
        requested.forEach(mediaId -> requireAttachable(postId, states.get(mediaId)));
        if (current.equals(requested)) {
            return;
        }

        for (UUID mediaId : current) {
            if (!requestedIds.contains(mediaId)) {
                attachments.retirePostAttachment(postId, states.get(mediaId).getId());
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
            PostAttachmentState state = attachments
                .lockMedia(mediaId)
                .filter(candidate -> uploaderId.equals(candidate.getUploaderId()))
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
            states.put(mediaId, state);
        }
        return states;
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

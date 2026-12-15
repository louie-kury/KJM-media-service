package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.application.model.PostAttachmentState;
import com.louiekury.media.upload.application.port.in.dto.SyncPostAttachmentsRequestDto;
import com.louiekury.media.upload.application.port.out.SyncPostAttachmentsPort;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ApplyPostAttachmentListService implements ApplyPostAttachmentList {
    private final SyncPostAttachmentsPort attachments;

    public ApplyPostAttachmentListService(SyncPostAttachmentsPort attachments) {
        this.attachments = attachments;
    }

    @Override
    @Transactional
    public void apply(SyncPostAttachmentsRequestDto request, Set<UUID> requestedIds) {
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

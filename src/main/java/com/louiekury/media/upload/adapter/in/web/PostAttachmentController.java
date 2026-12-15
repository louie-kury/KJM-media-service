package com.louiekury.media.upload.adapter.in.web;

import com.louiekury.media.global.adapter.in.web.security.GatewayPostAttachmentFilter;
import com.louiekury.media.upload.adapter.in.web.mapper.PostAttachmentVoMapper;
import com.louiekury.media.upload.adapter.in.web.vo.PostAttachmentRequestVo;
import com.louiekury.media.upload.adapter.in.web.vo.SyncPostAttachmentsRequestVo;
import com.louiekury.media.upload.application.port.in.command.AttachPostMediaUseCase;
import com.louiekury.media.upload.application.port.in.command.RetainPostPhotosUseCase;
import com.louiekury.media.upload.application.port.in.command.SyncPostAttachmentsUseCase;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@Hidden
@RestController
@RequestMapping(GatewayPostAttachmentFilter.POSTS_PATH)
public class PostAttachmentController {
    private final AttachPostMediaUseCase attachments;
    private final SyncPostAttachmentsUseCase syncPostAttachmentsUseCase;
    private final RetainPostPhotosUseCase retention;

    public PostAttachmentController(
        AttachPostMediaUseCase attachments,
        SyncPostAttachmentsUseCase syncPostAttachmentsUseCase,
        RetainPostPhotosUseCase retention
    ) {
        this.attachments = attachments;
        this.syncPostAttachmentsUseCase = syncPostAttachmentsUseCase;
        this.retention = retention;
    }

    @PostMapping("/{postId}/attachments")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void attach(
        @PathVariable String postId,
        @RequestBody PostAttachmentRequestVo body,
        HttpServletRequest request
    ) {
        requireAuthenticatedService(request);
        attachments
            .attachPostMedia(
                PostAttachmentVoMapper.requireUuid(postId),
                PostAttachmentVoMapper.requireUuid(body.getMediaId()),
                PostAttachmentVoMapper.requireUuid(body.getUploaderId())
            );
    }

    @PutMapping("/{postId}/attachments")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void sync(
        @PathVariable String postId,
        @Valid @RequestBody SyncPostAttachmentsRequestVo body,
        HttpServletRequest request
    ) {
        requireAuthenticatedService(request);
        syncPostAttachmentsUseCase.sync(PostAttachmentVoMapper.toSyncRequest(postId, body));
    }

    @PutMapping("/{postId}/attachments/retention")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void retain(@PathVariable String postId, HttpServletRequest request) {
        requireAuthenticatedService(request);
        retention.retain(PostAttachmentVoMapper.requireUuid(postId));
    }

    private static void requireAuthenticatedService(HttpServletRequest request) {
        if (!Boolean.TRUE.equals(request.getAttribute(GatewayPostAttachmentFilter.AUTHENTICATED_ATTRIBUTE))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
    }
}

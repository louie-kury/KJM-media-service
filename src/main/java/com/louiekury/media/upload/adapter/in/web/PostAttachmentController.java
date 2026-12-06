package com.louiekury.media.upload.adapter.in.web;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.global.adapter.in.web.security.GatewayPostAttachmentFilter;
import com.louiekury.media.upload.adapter.in.web.vo.PostAttachmentRequestVo;
import com.louiekury.media.upload.application.port.in.command.AttachPostMediaUseCase;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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

    public PostAttachmentController(AttachPostMediaUseCase attachments) {
        this.attachments = attachments;
    }

    @PostMapping(path = "/{postId}/attachments", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void attach(
        @PathVariable String postId,
        @RequestBody PostAttachmentRequestVo body,
        HttpServletRequest request
    ) {
        if (!Boolean.TRUE.equals(request.getAttribute(GatewayPostAttachmentFilter.AUTHENTICATED_ATTRIBUTE))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        attachments
            .attachPostMedia(requireUuid(postId), requireUuid(body.getMediaId()), requireUuid(body.getUploaderId()));
    }

    private static UUID requireUuid(String value) {
        if (value == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
        }
        try {
            UUID uuid = UUID.fromString(value);
            if (uuid.toString().equalsIgnoreCase(value)) {
                return uuid;
            }
        } catch (IllegalArgumentException malformedUuid) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
        }
        throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
    }
}

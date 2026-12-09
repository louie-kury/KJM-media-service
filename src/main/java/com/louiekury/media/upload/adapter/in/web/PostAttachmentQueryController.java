package com.louiekury.media.upload.adapter.in.web;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.global.adapter.in.web.security.GatewayIdentityFilter;
import com.louiekury.media.upload.adapter.in.web.response.ApiResponse;
import com.louiekury.media.upload.adapter.out.mysql.repository.PostAttachmentRow;
import com.louiekury.media.upload.adapter.out.mysql.repository.PublishedMediaJpaRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(GatewayIdentityFilter.UPLOAD_PATH)
public class PostAttachmentQueryController {
    private final PublishedMediaJpaRepository media;

    public PostAttachmentQueryController(PublishedMediaJpaRepository media) {
        this.media = media;
    }

    @GetMapping("/attachments")
    public ApiResponse<List<PostAttachmentItem>> list(
        @RequestParam String targetType,
        @RequestParam String targetUuid
    ) {
        if (!"POST".equals(targetType)) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
        }
        List<String> postIds = List
            .of(targetUuid.split(","))
            .stream()
            .map(String::trim)
            .filter(value -> !value.isEmpty())
            .toList();
        if (postIds.isEmpty() || postIds.size() > 50 || postIds.stream().anyMatch(id -> !isUuid(id))) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
        }
        List<PostAttachmentItem> items = media
            .findPostAttachments(postIds)
            .stream()
            .map(PostAttachmentQueryController::item)
            .toList();
        return ApiResponse.of(items);
    }

    private static PostAttachmentItem item(PostAttachmentRow row) {
        return new PostAttachmentItem(row.getTargetUuid(), row.getMediaId(), row.getSortOrder());
    }

    private static boolean isUuid(String value) {
        try {
            return UUID.fromString(value).toString().equalsIgnoreCase(value);
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    public record PostAttachmentItem(String targetUuid, String mediaId, long sortOrder) {
    }
}

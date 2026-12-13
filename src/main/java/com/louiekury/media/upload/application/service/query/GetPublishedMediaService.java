package com.louiekury.media.upload.application.service.query;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.application.model.PostMediaAccess;
import com.louiekury.media.upload.application.port.in.dto.GetPublishedMediaResultDto;
import com.louiekury.media.upload.application.port.in.query.GetPublishedMediaUseCase;
import com.louiekury.media.upload.application.port.out.GetPostMediaAccessPort;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import com.louiekury.media.upload.application.port.out.MemberProfilePhotoStorePort;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class GetPublishedMediaService implements GetPublishedMediaUseCase {
    private final MediaAccessStorePort media;
    private final GetPostMediaAccessPort posts;
    private final MemberProfilePhotoStorePort profiles;

    public GetPublishedMediaService(
        MediaAccessStorePort media,
        GetPostMediaAccessPort posts,
        MemberProfilePhotoStorePort profiles
    ) {
        this.media = media;
        this.posts = posts;
        this.profiles = profiles;
    }

    @Override
    public GetPublishedMediaResultDto getPublishedMedia(UUID mediaId, UUID viewerId) {
        var entry = media.find(mediaId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        var detail = entry.getDetail();
        if (detail.getUsage() == MediaUsage.MEMBER_PROFILE) {
            UUID accountId = entry.getTargetId();
            if (!entry.isProfilePhotoOf(accountId) || !profiles.isCurrent(accountId, mediaId)) {
                throw new BusinessException(ErrorCode.NOT_FOUND);
            }
            return new GetPublishedMediaResultDto(detail, entry.getObjectKey(), true);
        }
        if (entry.getTargetType() == null && entry.getTargetId() == null) {
            if (viewerId == null || !viewerId.equals(entry.getUploaderId())) {
                throw new BusinessException(ErrorCode.NOT_FOUND);
            }
            return new GetPublishedMediaResultDto(detail, entry.getObjectKey(), false);
        }
        if (!"POST".equals(entry.getTargetType()) || entry.getTargetId() == null
            || detail.getUsage() != MediaUsage.POST_ATTACHMENT) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        var access = posts.getPostMediaAccess(entry.getTargetId(), mediaId, viewerId);
        if (access == null) {
            throw new BusinessException(ErrorCode.MEDIA_ACCESS_UNAVAILABLE);
        }
        if (access == PostMediaAccess.DENIED || (access == PostMediaAccess.PRIVATE && viewerId == null)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return new GetPublishedMediaResultDto(detail, entry.getObjectKey(), access == PostMediaAccess.PUBLIC);
    }
}

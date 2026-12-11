package com.louiekury.media.upload.application.service.query;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.application.model.MediaAccessEntry;
import com.louiekury.media.upload.application.model.PostMediaAccess;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.out.GetPostMediaAccessPort;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

class GetPublishedMediaServiceTest {
    private final UUID mediaId = UUID.randomUUID();
    private final UUID postId = UUID.randomUUID();

    @Test
    @DisplayName("비회원이 미연결 파일이나 제한 용도 파일을 요청하면 게시판 조회 없이 접근을 거절한다")
    void anonymousViewerCannotReadUnattachedOrRestrictedFiles() {
        assertHidden(entry(MediaUsage.POST_ATTACHMENT, null, null));
        assertHidden(entry(MediaUsage.HEALTH_ATTACHMENT, "HEALTH", postId));
        assertHidden(entry(MediaUsage.MEMBER_PROFILE, "POST", postId));
        assertHidden(entry(MediaUsage.CONSULTATION_ATTACHMENT, "CONSULTATION", postId));
    }

    @Test
    @DisplayName("공개 파일의 게시글이 삭제되면 파일을 숨기고 확인 장애는 별도 오류로 구분한다")
    void hidesPreviouslyPublicFileAndDistinguishesUnavailableAccess() {
        var access = new AtomicReference<>(PostMediaAccess.PUBLIC);
        var media = store(entry(MediaUsage.POST_ATTACHMENT, "POST", postId));
        GetPostMediaAccessPort posts = (post, file, viewer) -> {
            assertEquals(postId, post);
            assertEquals(mediaId, file);
            assertNull(viewer);
            return access.get();
        };
        var service = new GetPublishedMediaService(media, posts);
        assertEquals("file-key", service.getPublishedMedia(mediaId, null).getObjectKey());
        access.set(PostMediaAccess.DENIED);
        assertDenied(service, ErrorCode.NOT_FOUND);
        access.set(null);
        assertDenied(service, ErrorCode.MEDIA_ACCESS_UNAVAILABLE);
    }

    private void assertHidden(MediaAccessEntry entry) {
        assertDenied(new GetPublishedMediaService(store(entry), (post, media, viewer) -> fail()), ErrorCode.NOT_FOUND);
    }

    private void assertDenied(GetPublishedMediaService service, ErrorCode expected) {
        var error = assertThrows(BusinessException.class, () -> service.getPublishedMedia(mediaId, null));
        assertEquals(expected, error.getErrorCode());
    }

    private MediaAccessEntry entry(MediaUsage usage, String targetType, UUID targetId) {
        var detail = UploadMediaResultDto.of(mediaId, "file.jpg", "image/jpeg", 1, usage, Instant.EPOCH);
        return new MediaAccessEntry(detail, UUID.randomUUID(), "file-key", targetType, targetId);
    }

    private MediaAccessStorePort store(MediaAccessEntry entry) {
        return new MediaAccessStorePort() {
            @Override
            public Optional<MediaAccessEntry> find(UUID id) {
                return Optional.of(entry);
            }

            @Override
            public void abandon(UUID id, UUID uploaderId) {
                fail();
            }

            @Override
            public void attachPost(UUID id, UUID uploaderId, UUID targetId) {
                fail();
            }
        };
    }
}

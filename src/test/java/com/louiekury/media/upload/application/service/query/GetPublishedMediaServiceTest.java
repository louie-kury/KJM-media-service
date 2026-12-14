package com.louiekury.media.upload.application.service.query;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.application.model.MediaAccessEntry;
import com.louiekury.media.upload.application.model.PostMediaAccess;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.out.GetPetMediaAccessPort.PetMediaAccess;
import com.louiekury.media.upload.application.port.out.GetPostMediaAccessPort;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import com.louiekury.media.upload.application.port.out.MemberProfilePhotoStorePort;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiPredicate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class GetPublishedMediaServiceTest {
    private final UUID mediaId = UUID.randomUUID();
    private final UUID postId = UUID.randomUUID();

    @Test
    @DisplayName("비회원이 미연결 파일이나 제한 용도 파일을 요청하면 게시판 조회 없이 접근을 거절한다")
    void anonymousViewerCannotReadUnattachedOrRestrictedFiles() {
        assertHidden(entry(MediaUsage.POST_ATTACHMENT, null, null));
        assertHidden(entry(MediaUsage.PET_PROFILE, "PET", UUID.randomUUID()));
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
        var service = new GetPublishedMediaService(
            media,
            posts,
            profileState((account, photo) -> fail()),
            (pet, photo, viewer) -> fail()
        );
        assertEquals("file-key", service.getPublishedMedia(mediaId, null).getObjectKey());
        access.set(PostMediaAccess.DENIED);
        assertDenied(service, ErrorCode.NOT_FOUND);
        access.set(null);
        assertDenied(service, ErrorCode.MEDIA_ACCESS_UNAVAILABLE);
    }

    @Test
    @DisplayName("미디어에 반영된 회원 상태에서 현재 사진으로 확인된 경우에만 비회원에게 공개한다")
    void profilePhotoRequiresCurrentMemberStateForAnonymousViewer() {
        UUID accountId = UUID.randomUUID();
        var current = new AtomicBoolean();
        var detail = UploadMediaResultDto
            .of(mediaId, "file.jpg", "image/jpeg", 1, MediaUsage.MEMBER_PROFILE, Instant.EPOCH);
        var profile = new MediaAccessEntry(detail, accountId, "file-key", "PROFILE", accountId);
        var profiles = profileState((target, file) -> {
            assertEquals(accountId, target);
            assertEquals(mediaId, file);
            return current.get();
        });
        var service = new GetPublishedMediaService(
            store(profile),
            (post, file, viewer) -> fail(),
            profiles,
            (pet, photo, viewer) -> fail()
        );
        assertDenied(service, ErrorCode.NOT_FOUND);
        current.set(true);
        var result = service.getPublishedMedia(mediaId, null);
        assertEquals("file-key", result.getObjectKey());
        assertTrue(result.isPublicFile());
        current.set(false);
        assertDenied(service, ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("현재 반려동물 사진만 비공개로 반환하고 접근 거절과 확인 장애를 구분한다")
    void petPhotoRequiresCurrentPetAccessAndRemainsPrivate() {
        UUID petId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        var state = new AtomicReference<>(PetMediaAccess.ALLOWED);
        var detail = UploadMediaResultDto
            .of(mediaId, "file.jpg", "image/jpeg", 1, MediaUsage.PET_PROFILE, Instant.EPOCH);
        var service = new GetPublishedMediaService(
            store(new MediaAccessEntry(detail, ownerId, "file-key", "PET", petId)),
            (post, photo, viewer) -> fail(),
            profileState((account, photo) -> fail()),
            (target, photo, viewer) -> {
                assertEquals(petId, target);
                assertEquals(mediaId, photo);
                return ownerId.equals(viewer) ? state.get() : PetMediaAccess.DENIED;
            }
        );

        var allowed = service.getPublishedMedia(mediaId, ownerId);
        assertEquals("file-key", allowed.getObjectKey());
        assertFalse(allowed.isPublicFile());
        assertPetDenied(service, otherId, ErrorCode.NOT_FOUND);

        state.set(PetMediaAccess.DENIED);
        assertPetDenied(service, ownerId, ErrorCode.NOT_FOUND);
        state.set(PetMediaAccess.UNAVAILABLE);
        assertPetDenied(service, ownerId, ErrorCode.MEDIA_ACCESS_UNAVAILABLE);
    }

    private void assertPetDenied(GetPublishedMediaService service, UUID viewerId, ErrorCode expected) {
        var error = assertThrows(BusinessException.class, () -> service.getPublishedMedia(mediaId, viewerId));
        assertEquals(expected, error.getErrorCode());
    }

    private void assertHidden(MediaAccessEntry entry) {
        var service = new GetPublishedMediaService(
            store(entry),
            (post, media, viewer) -> fail(),
            profileState((account, photo) -> fail()),
            (pet, photo, viewer) -> fail()
        );
        assertDenied(service, ErrorCode.NOT_FOUND);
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
            public UploadMediaResultDto attachProfile(UUID id, UUID accountId) {
                return fail();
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

    private MemberProfilePhotoStorePort profileState(BiPredicate<UUID, UUID> current) {
        return new MemberProfilePhotoStorePort() {
            @Override
            public boolean isCurrent(UUID accountId, UUID mediaId) {
                return current.test(accountId, mediaId);
            }

            @Override
            public EventState lockEvent(UUID accountId, UUID eventId, int partition, long offset) {
                return fail();
            }

            @Override
            public void saveEvent(
                UUID accountId,
                UUID mediaId,
                boolean withdrawn,
                UUID eventId,
                int partition,
                long offset
            ) {
                fail();
            }
        };
    }
}

package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.application.model.DirectUploadSession;
import com.louiekury.media.upload.application.model.MediaKeyPrefix;
import com.louiekury.media.upload.application.port.in.dto.DirectUploadStartRequestDto;
import com.louiekury.media.upload.application.port.out.DirectUploadSessionPort;
import com.louiekury.media.upload.application.port.out.PublishDirectMediaPort;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationUseCase;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DirectUploadServiceTest {
    private static final Instant START = Instant.parse("2026-12-03T02:00:00Z");
    private static final Duration URL_LIFETIME = Duration.ofMinutes(5);
    private static final Duration SESSION_LIFETIME = Duration.ofMinutes(30);

    @Test
    @DisplayName("최초 URL이 0.5초 남고 후보가 없으면 같은 세션에 새 URL을 발급한다")
    void renewsUrlForSameSessionWhenInitialUrlBecomesTooShort() {
        var fixture = new Fixture(URL_LIFETIME);
        var initial = fixture.service.start(fixture.request);
        fixture.clock.current = initial.getUploadUrlExpiresAt().minusMillis(500);

        var retried = fixture.service.start(fixture.request);

        assertEquals(initial.getUploadId(), retried.getUploadId());
        assertNotNull(retried.getUploadUrl());
        assertEquals(fixture.clock.instant().plus(URL_LIFETIME), retried.getUploadUrlExpiresAt());
        assertTrue(retried.getUploadUrlExpiresAt().isBefore(retried.getSessionExpiresAt()));
        assertEquals(List.of(URL_LIFETIME, URL_LIFETIME), fixture.signedValidities);
    }

    @Test
    @DisplayName("최초 URL이 0.5초 남아도 후보가 이미 있으면 같은 세션을 URL 없이 반환한다")
    void returnsExistingSessionWithoutUrlWhenCandidateExists() {
        var fixture = new Fixture(URL_LIFETIME);
        var initial = fixture.service.start(fixture.request);
        fixture.clock.current = initial.getUploadUrlExpiresAt().minusMillis(500);
        fixture.candidatePresent = true;

        var retried = fixture.service.start(fixture.request);

        assertEquals(initial.getUploadId(), retried.getUploadId());
        assertNull(retried.getUploadUrl());
        assertNull(retried.getUploadUrlExpiresAt());
        assertEquals(List.of(URL_LIFETIME), fixture.signedValidities);
    }

    @Test
    @DisplayName("세션 저장에 시간이 들어도 최초 URL은 저장 직후부터 설정된 1초 동안 유효하다")
    void signsInitialUrlAfterTheSessionIsStored() {
        var fixture = new Fixture(Duration.ofSeconds(1));
        fixture.sessions.insertElapsed = Duration.ofMillis(100);

        var started = fixture.service.start(fixture.request);

        assertNotNull(started.getUploadUrl());
        assertEquals(START.plusMillis(1_100), started.getUploadUrlExpiresAt());
        assertEquals(START.plus(SESSION_LIFETIME), started.getSessionExpiresAt());
        assertEquals(List.of(Duration.ofSeconds(1)), fixture.signedValidities);
    }

    @Test
    @DisplayName("후보 없이 세션이 0.5초 남으면 같은 세션을 URL 없이 반환한다")
    void returnsExistingSessionWithoutUrlWhenSessionHasLessThanOneSecond() {
        var fixture = new Fixture(URL_LIFETIME);
        var initial = fixture.service.start(fixture.request);
        fixture.clock.current = initial.getSessionExpiresAt().minusMillis(500);

        var retried = fixture.service.start(fixture.request);

        assertEquals(initial.getUploadId(), retried.getUploadId());
        assertNull(retried.getUploadUrl());
        assertNull(retried.getUploadUrlExpiresAt());
        assertEquals(List.of(URL_LIFETIME), fixture.signedValidities);
    }

    @Test
    @DisplayName("실제 세션 만료 시각에는 업로드 세션 만료 오류를 반환한다")
    void rejectsRetryAtTheActualSessionDeadline() {
        var fixture = new Fixture(URL_LIFETIME);
        var initial = fixture.service.start(fixture.request);
        fixture.clock.current = initial.getSessionExpiresAt();

        var failure = assertThrows(BusinessException.class, () -> fixture.service.start(fixture.request));

        assertEquals(ErrorCode.DIRECT_UPLOAD_EXPIRED, failure.getErrorCode());
        assertEquals(List.of(URL_LIFETIME), fixture.signedValidities);
    }

    @Test
    @DisplayName("후보 조회 중 실제 세션이 만료되면 새 URL을 서명할 수 없다")
    void checksSessionDeadlineAfterTheCandidateLookup() {
        var fixture = new Fixture(URL_LIFETIME);
        var initial = fixture.service.start(fixture.request);
        fixture.clock.current = initial.getSessionExpiresAt().minusSeconds(2);
        fixture.lookupElapsed = Duration.ofSeconds(2);

        var failure = assertThrows(BusinessException.class, () -> fixture.service.start(fixture.request));

        assertEquals(ErrorCode.DIRECT_UPLOAD_EXPIRED, failure.getErrorCode());
        assertEquals(List.of(URL_LIFETIME), fixture.signedValidities);
    }

    @Test
    @DisplayName("반려동물 사진 신규 발급 플래그를 지키고 요청 키가 같아도 기존 세션의 사용처를 바꾸지 않는다")
    void gatesNewPetUploadsAndPreservesSessionUsageOnRetry() {
        var disabled = new Fixture(URL_LIFETIME);
        var request = petRequest(disabled);
        var unavailable = assertThrows(BusinessException.class, () -> disabled.service.start(request));
        assertEquals(ErrorCode.STORAGE_UNAVAILABLE, unavailable.getErrorCode());
        assertTrue(disabled.signedValidities.isEmpty());

        var enabled = new Fixture(URL_LIFETIME, true);
        var started = enabled.service.start(request);
        assertEquals(MediaUsage.PET_PROFILE, enabled.sessions.stored.getUsage());
        assertEquals(started.getUploadId(), enabled.service.start(request).getUploadId());

        var conflict = assertThrows(BusinessException.class, () -> enabled.service.start(enabled.request));
        assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT, conflict.getErrorCode());
    }

    private static DirectUploadStartRequestDto petRequest(Fixture fixture) {
        var request = fixture.request;
        return new DirectUploadStartRequestDto(
            request.getUploaderId(),
            request.getIdempotencyKey(),
            MediaUsage.PET_PROFILE,
            request.getFileName(),
            request.getContentType(),
            request.getFileSize()
        );
    }

    private static final class Fixture {
        private final MutableClock clock = new MutableClock();
        private final SingleSessionStore sessions = new SingleSessionStore(clock);
        private final List<Duration> signedValidities = new ArrayList<>();
        private final DirectUploadStartRequestDto request = new DirectUploadStartRequestDto(
            UUID.fromString("bba06f5a-c858-40c3-acd3-6db40831cd48"),
            "direct-url-boundary",
            MediaUsage.POST_ATTACHMENT,
            "fixture.png",
            "image/png",
            137L
        );
        private final DirectUploadService service;
        private boolean candidatePresent;
        private Duration lookupElapsed = Duration.ZERO;

        Fixture(Duration urlLifetime) {
            this(urlLifetime, false);
        }

        Fixture(Duration urlLifetime, boolean petProfileEnabled) {
            service = new DirectUploadService(sessions, (key, size, validity) -> {
                signedValidities.add(validity);
                return "https://test-storage.invalid/upload-" + signedValidities.size();
            }, key -> {
                clock.current = clock.current.plus(lookupElapsed);
                if (!candidatePresent) {
                    throw new BusinessException(ErrorCode.NOT_FOUND);
                }
                return InputStream.nullInputStream();
            },
                unused(PublishDirectMediaPort.class),
                clock,
                new MediaKeyPrefix("dev/media/"),
                urlLifetime,
                SESSION_LIFETIME,
                Duration.ofMinutes(5),
                Duration.ofHours(24),
                unused(CreateMediaValidationUseCase.class),
                true,
                false,
                petProfileEnabled
            );
        }
    }

    private static final class SingleSessionStore implements DirectUploadSessionPort {
        private final MutableClock clock;
        private DirectUploadSession stored;
        private Duration insertElapsed = Duration.ZERO;

        SingleSessionStore(MutableClock clock) {
            this.clock = clock;
        }

        @Override
        public boolean insert(DirectUploadSession session) {
            clock.current = clock.current.plus(insertElapsed);
            if (stored != null) {
                return false;
            }
            stored = session;
            return true;
        }

        @Override
        public Optional<DirectUploadSession> findByRequest(UUID uploaderId, String idempotencyKey) {
            return Optional
                .ofNullable(stored)
                .filter(session -> session.getUploaderId().equals(uploaderId))
                .filter(session -> session.getIdempotencyKey().equals(idempotencyKey));
        }

        @Override
        public Optional<DirectUploadSession> findById(UUID uploadId) {
            return Optional.ofNullable(stored).filter(session -> session.getId().equals(uploadId));
        }

        @Override
        public boolean claim(UUID uploadId, UUID token, Instant now, Instant until) {
            throw new AssertionError("start should not acquire a completion lease");
        }

        @Override
        public void release(UUID uploadId, UUID token) {
            throw new AssertionError("start should not release a completion lease");
        }

        @Override
        public void reject(UUID uploadId, UUID token, ErrorCode reason) {
            throw new AssertionError("start should not change the session to rejected");
        }
    }

    private static final class MutableClock extends Clock {
        private Instant current = START;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(current, zone);
        }

        @Override
        public Instant instant() {
            return current;
        }
    }

    private static <T> T unused(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            throw new AssertionError("start should not call " + method.getName());
        }));
    }
}

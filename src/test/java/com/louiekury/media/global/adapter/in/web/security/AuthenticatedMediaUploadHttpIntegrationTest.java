package com.louiekury.media.global.adapter.in.web.security;

import com.louiekury.media.MediaApplication;
import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.storage.adapter.out.file.LocalTemporaryMediaFileAdapter;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageService;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageUseCase;
import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageResultDto;
import com.louiekury.media.storage.application.port.out.CreateMediaObjectPort;
import com.louiekury.media.storage.application.port.out.GetMediaObjectPort;
import com.louiekury.media.upload.application.model.DirectUploadSession;
import com.louiekury.media.upload.application.model.MediaAccessEntry;
import com.louiekury.media.upload.application.model.PostMediaAccess;
import com.louiekury.media.upload.application.port.in.command.AbandonMediaUseCase;
import com.louiekury.media.upload.application.port.in.command.AttachPostMediaUseCase;
import com.louiekury.media.upload.application.port.in.command.ManageProfilePhotoUseCase;
import com.louiekury.media.upload.application.port.in.command.PostAttachmentOperationUseCase;
import com.louiekury.media.upload.application.port.in.command.RetainPostPhotosUseCase;
import com.louiekury.media.upload.application.port.in.command.UploadMediaUseCase;
import com.louiekury.media.upload.application.port.in.dto.ProfilePhotoAttachmentResultDto;
import com.louiekury.media.upload.application.port.in.dto.SyncPostAttachmentsRequestDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaRequestDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.out.DirectUploadSessionPort;
import com.louiekury.media.upload.application.port.out.GetPostMediaAccessPort;
import com.louiekury.media.upload.application.port.out.PresignDirectUploadPort;
import com.louiekury.media.upload.application.port.out.PublishDirectMediaPort;
import com.louiekury.media.upload.application.service.MediaAccess;
import com.louiekury.media.validation.adapter.out.file.MediaContentSignatureAdapter;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationService;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthenticatedMediaUploadHttpIntegrationTest {
    private static final UUID ACCOUNT_ID = UUID.fromString("bba06f5a-c858-40c3-acd3-6db40831cd48");
    private static final UUID MEDIA_ID = UUID.fromString("ffe25d38-098b-4aae-9680-c92078d3df88");
    private static final UUID PROFILE_ATTACHMENT_ID = UUID.fromString("903537c0-b135-4870-898d-b2eac6015c62");
    private static final String BOUNDARY = "test-multipart-boundary";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 1, 2};
    private static final byte[] MP4 = {0, 0, 0, 20, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 0, 0, 'i', 's', 'o',
            'm'};
    private static final AtomicReference<UploadMediaRequestDto> FORWARDED = new AtomicReference<>();
    private static final AtomicReference<MediaAccessEntry> ENTRY = new AtomicReference<>();
    private static final Map<UUID, UUID> ATTACHMENTS = new ConcurrentHashMap<>();
    private static final AtomicInteger ATTACHMENT_ATTEMPTS = new AtomicInteger();
    private static final AtomicReference<UUID> RETAINED_POST = new AtomicReference<>();
    private static final AtomicBoolean MEDIA_ABANDONED = new AtomicBoolean();
    private static final AtomicReference<PostMediaAccess> ACCESS = new AtomicReference<>();
    private static final AtomicInteger OBJECT_READS = new AtomicInteger();
    private static final AtomicReference<Runnable> OBJECT_CLOSED = new AtomicReference<>();
    private static final AtomicReference<StorageFailure> OBJECT_FAILURE = new AtomicReference<>();
    private static final AtomicReference<UUID> POST_VIEWER = new AtomicReference<>();
    private static final AtomicReference<InputStream> STREAM = new AtomicReference<>();
    private static final DirectSessionStore DIRECT_SESSIONS = new DirectSessionStore();
    private static final Map<UUID, UploadMediaResultDto> DIRECT_RESULTS = new ConcurrentHashMap<>();
    private static final Map<String, byte[]> DIRECT_OBJECTS = new ConcurrentHashMap<>();
    private static final AtomicReference<String> CANDIDATE_KEY = new AtomicReference<>();
    private static final AtomicInteger FINAL_WRITES = new AtomicInteger();
    private static final AtomicBoolean FAIL_PUBLICATION = new AtomicBoolean();
    private static final UUID POST_ID = UUID.fromString("00000000-0000-4000-8000-000000000035");
    private static final String MEMBER_TEST_SECRET = "한".repeat(20) + "test";
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private static ConfigurableApplicationContext context;
    private static URI uploadUri;

    @BeforeAll
    static void startMediaHttpServer() {
        context = openMediaHttpServer(
            "--spring.profiles.active=dev",
            "--media.security.internal-token-secret=" + GatewayTestToken.TEST_SECRET,
            "--media.security.member-profile-token-secret=" + MEMBER_TEST_SECRET
        );
        uploadUri = serverUri(context).resolve("/api/media");
    }

    private static ConfigurableApplicationContext openMediaHttpServer(String... overrides) {
        var arguments = new ArrayList<>(
            List
                .of(
                    "--server.address=127.0.0.1",
                    "--server.port=0",
                    "--spring.cloud.discovery.enabled=false",
                    "--eureka.client.enabled=false",
                    "--spring.datasource.url=jdbc:mysql://127.0.0.1:3306/media_test",
                    "--spring.datasource.username=test",
                    "--spring.datasource.password=test",
                    "--spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
                    "--spring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false",
                    "--spring.jpa.hibernate.ddl-auto=none",
                    "--spring.servlet.multipart.max-file-size=1KB",
                    "--spring.servlet.multipart.max-request-size=4KB",
                    "--media.s3.bucket=test-bucket",
                    "--media.s3.region=ap-northeast-2",
                    "--media.direct-upload.enabled=true"
                )
        );
        arguments.addAll(List.of(overrides));
        return new SpringApplicationBuilder(MediaApplication.class).initializers(app -> {
            var registry = (BeanDefinitionRegistry) app.getBeanFactory();
            registerDirectUploadFixtures(registry);
            primary(registry, ReadStore.class, ReadStore::new);
            primary(registry, RetainPostPhotosUseCase.class, () -> RETAINED_POST::set);
            primary(registry, GetPostMediaAccessPort.class, () -> (postId, mediaId, viewerId) -> {
                assertEquals(POST_ID, postId);
                assertEquals(MEDIA_ID, mediaId);
                POST_VIEWER.set(viewerId);
                if (ACCESS.get() == null) {
                    throw new BusinessException(ErrorCode.MEDIA_ACCESS_UNAVAILABLE);
                }
                return ACCESS.get();
            });
            primary(registry, GetMediaObjectPort.class, () -> key -> {
                OBJECT_READS.incrementAndGet();
                if (OBJECT_FAILURE.get() != null) {
                    throw new StorageException(OBJECT_FAILURE.get(), key);
                }
                if (STREAM.get() != null) {
                    return STREAM.get();
                }
                byte[] directObject = DIRECT_OBJECTS.get(key);
                if (directObject != null) {
                    return new ByteArrayInputStream(directObject);
                }
                if (key.equals(CANDIDATE_KEY.get())) {
                    throw new StorageException(StorageFailure.OBJECT_NOT_FOUND, key);
                }
                byte[] content = switch (key) {
                    case "post-image" -> PNG;
                    case "post-video" -> MP4;
                    default -> throw new AssertionError("unknown object");
                };
                var onClose = OBJECT_CLOSED.get();
                return new ByteArrayInputStream(content) {
                    @Override
                    public void close() throws IOException {
                        super.close();
                        if (onClose != null) {
                            onClose.run();
                        }
                    }
                };
            });
            var stub = new RootBeanDefinition(UploadMediaUseCase.class, () -> (UploadMediaUseCase) command -> {
                FORWARDED.set(command);
                return UploadMediaResultDto
                    .of(
                        MEDIA_ID,
                        command.getFileName(),
                        command.getContentType(),
                        PNG.length,
                        command.getUsage(),
                        Instant.parse("2026-12-01T00:00:00Z")
                    );
            });
            stub.setPrimary(true);
            registry.registerBeanDefinition("testUploadMediaUseCase", stub);
        }).web(WebApplicationType.SERVLET).run(arguments.toArray(String[]::new));
    }

    private static URI serverUri(ConfigurableApplicationContext server) {
        return URI.create("http://127.0.0.1:" + server.getEnvironment().getProperty("local.server.port"));
    }

    @AfterAll
    static void closeMediaHttpServer() {
        if (context != null) {
            context.close();
        }
    }

    @BeforeEach
    void resetForwardedRequest() {
        FORWARDED.set(null);
        ACCESS.set(null);
        ENTRY.set(null);
        ATTACHMENTS.clear();
        ATTACHMENT_ATTEMPTS.set(0);
        RETAINED_POST.set(null);
        MEDIA_ABANDONED.set(false);
        OBJECT_READS.set(0);
        OBJECT_CLOSED.set(null);
        OBJECT_FAILURE.set(null);
        POST_VIEWER.set(null);
        STREAM.set(null);
        DIRECT_SESSIONS.clear();
        DIRECT_RESULTS.clear();
        DIRECT_OBJECTS.clear();
        CANDIDATE_KEY.set(null);
        FINAL_WRITES.set(0);
        FAIL_PUBLICATION.set(false);
    }

    private static <T> void primary(BeanDefinitionRegistry registry, Class<T> type, Supplier<T> instance) {
        var bean = new RootBeanDefinition(type, instance);
        bean.setPrimary(true);
        registry.registerBeanDefinition("test" + type.getSimpleName(), bean);
    }

    private static void registerDirectUploadFixtures(BeanDefinitionRegistry registry) {
        primary(registry, DirectUploadSessionPort.class, () -> DIRECT_SESSIONS);
        primary(registry, PresignDirectUploadPort.class, () -> (key, size, validity) -> {
            CANDIDATE_KEY.set(key);
            return "https://test-storage.invalid/direct-upload";
        });
        CreateMediaObjectPort store = (key, file, type, size, checksum) -> {
            try {
                byte[] contents = Files.readAllBytes(file);
                assertArrayEquals(PNG, contents);
                assertEquals(contents.length, size);
                assertEquals(sha256(contents), checksum);
                assertTrue(!key.equals(CANDIDATE_KEY.get()));
                assertNull(DIRECT_OBJECTS.putIfAbsent(key, contents));
                FINAL_WRITES.incrementAndGet();
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        };
        primary(registry, CreateMediaStorageUseCase.class, () -> {
            var files = new LocalTemporaryMediaFileAdapter();
            var validation = new CreateMediaValidationService(new MediaContentSignatureAdapter());
            return new CreateMediaStorageService(validation, store, files, files, files);
        });
        primary(registry, PublishDirectMediaPort.class, () -> new PublishDirectMediaPort() {
            @Override
            public Optional<UploadMediaResultDto> findDirectUpload(UUID uploadId) {
                return Optional.ofNullable(DIRECT_RESULTS.get(uploadId));
            }

            @Override
            public Optional<UploadMediaResultDto> completeDirectUpload(
                DirectUploadSession session,
                UUID token,
                CreateMediaStorageResultDto stored,
                Instant completedAt
            ) {
                if (FAIL_PUBLICATION.getAndSet(false)) {
                    throw new DataIntegrityViolationException("isolated publication failure");
                }
                if (!DIRECT_SESSIONS.finish(session.getId(), token, completedAt)) {
                    return Optional.empty();
                }
                var result = UploadMediaResultDto
                    .of(
                        MEDIA_ID,
                        session.getFileName(),
                        session.getContentType(),
                        session.getSizeBytes(),
                        session.getUsage(),
                        Instant.parse("2026-12-01T00:00:00Z")
                    );
                DIRECT_RESULTS.put(session.getId(), result);
                return Optional.of(result);
            }
        });
    }

    private static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return Base64.getEncoder().encodeToString(digest);
        } catch (NoSuchAlgorithmException error) {
            throw new AssertionError(error);
        }
    }

    private static final class DirectSessionStore implements DirectUploadSessionPort {
        private final Map<UUID, DirectUploadSession> sessions = new HashMap<>();

        synchronized void clear() {
            sessions.clear();
        }

        @Override
        public synchronized boolean insert(DirectUploadSession session) {
            if (findByRequest(session.getUploaderId(), session.getIdempotencyKey()).isPresent()) {
                return false;
            }
            return sessions.putIfAbsent(session.getId(), session) == null;
        }

        @Override
        public synchronized Optional<DirectUploadSession> findByRequest(UUID uploaderId, String key) {
            return sessions
                .values()
                .stream()
                .filter(
                    session -> session.getUploaderId().equals(uploaderId) && session.getIdempotencyKey().equals(key)
                )
                .findFirst();
        }

        @Override
        public synchronized Optional<DirectUploadSession> findById(UUID id) {
            return Optional.ofNullable(sessions.get(id));
        }

        @Override
        public synchronized boolean claim(UUID id, UUID token, Instant now, Instant until) {
            var value = sessions.get(id);
            if (value == null || value.getCompletedAt() != null || value.getRejection() != null
                || value.getLeaseUntil() != null && value.getLeaseUntil().isAfter(now)) {
                return false;
            }
            sessions.put(id, withStatus(value, token, until, null, null));
            return true;
        }

        @Override
        public synchronized void release(UUID id, UUID token) {
            var value = sessions.get(id);
            if (value != null && token.equals(value.getLeaseToken())) {
                sessions.put(id, withStatus(value, null, null, null, null));
            }
        }

        synchronized boolean finish(UUID id, UUID token, Instant completedAt) {
            var value = sessions.get(id);
            if (value == null || !token.equals(value.getLeaseToken())) {
                return false;
            }
            sessions.put(id, withStatus(value, null, null, completedAt, null));
            return true;
        }

        @Override
        public synchronized void reject(UUID id, UUID token, ErrorCode rejection) {
            var value = sessions.get(id);
            if (value != null && token.equals(value.getLeaseToken())) {
                sessions.put(id, withStatus(value, null, null, null, rejection));
            }
        }

        synchronized void expireWithStaleLease(UUID id) {
            var value = sessions.get(id);
            Instant expired = Instant.now().minusSeconds(1);
            sessions
                .put(
                    id,
                    new DirectUploadSession(
                        id,
                        value.getUploaderId(),
                        value.getIdempotencyKey(),
                        value.getFileName(),
                        value.getContentType(),
                        value.getSizeBytes(),
                        expired.minusSeconds(1_800),
                        expired,
                        UUID.randomUUID(),
                        expired,
                        null,
                        null,
                        value.getObjectKey(),
                        value.isCleanupStarted(),
                        value.getUsage()
                    )
                );
        }

        private static DirectUploadSession withStatus(
            DirectUploadSession value,
            UUID token,
            Instant until,
            Instant completedAt,
            ErrorCode rejection
        ) {
            return new DirectUploadSession(
                value.getId(),
                value.getUploaderId(),
                value.getIdempotencyKey(),
                value.getFileName(),
                value.getContentType(),
                value.getSizeBytes(),
                value.getCreatedAt(),
                value.getExpiresAt(),
                token,
                until,
                completedAt,
                rejection,
                value.getObjectKey(),
                value.isCleanupStarted(),
                value.getUsage()
            );
        }
    }

    private static final class ReadStore
        implements
            MediaAccess,
            AbandonMediaUseCase,
            AttachPostMediaUseCase,
            PostAttachmentOperationUseCase,
            ManageProfilePhotoUseCase {
        @Override
        public void link(String key, UUID postId, UUID mediaId, UUID uploaderId) {
            assertEquals("board-1", key);
            attachPostMedia(postId, mediaId, uploaderId);
        }

        @Override
        public void retain(String key, UUID postId) {
            assertEquals("board-3", key);
            RETAINED_POST.set(postId);
        }

        @Override
        public void replace(String key, SyncPostAttachmentsRequestDto request) {
            assertEquals("board-2", key);
            assertEquals(POST_ID, request.getPostId());
            assertEquals(ACCOUNT_ID, request.getUploaderId());
            ATTACHMENT_ATTEMPTS.incrementAndGet();
            throw new BusinessException(
                request.getMediaIds().size() == 6 ? ErrorCode.INVALID_UPLOAD_INPUT : ErrorCode.IDEMPOTENCY_CONFLICT
            );
        }

        @Override
        public ProfilePhotoAttachmentResultDto attach(UUID accountId, UUID mediaId) {
            var entry = find(mediaId).orElseThrow();
            ENTRY
                .set(
                    new MediaAccessEntry(
                        entry.getDetail(),
                        entry.getUploaderId(),
                        entry.getObjectKey(),
                        "PROFILE",
                        accountId,
                        PROFILE_ATTACHMENT_ID
                    )
                );
            return new ProfilePhotoAttachmentResultDto(entry.getDetail(), PROFILE_ATTACHMENT_ID);
        }

        @Override
        public Optional<MediaAccessEntry> find(UUID id) {
            return MEDIA_ID.equals(id) && !MEDIA_ABANDONED.get() ? Optional.ofNullable(ENTRY.get()) : Optional.empty();
        }

        @Override
        public void attachPostMedia(UUID postId, UUID mediaId, UUID uploaderId) {
            ATTACHMENT_ATTEMPTS.incrementAndGet();
            find(mediaId)
                .filter(
                    media -> media.getUploaderId().equals(uploaderId)
                        && media.getDetail().getUsage() == MediaUsage.POST_ATTACHMENT
                )
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
            UUID existingPost = ATTACHMENTS.putIfAbsent(mediaId, postId);
            if (existingPost != null && !existingPost.equals(postId)) {
                throw new BusinessException(ErrorCode.MEDIA_IN_USE);
            }
        }

        @Override
        public void abandonMedia(UUID mediaId, UUID uploaderId) {
            var entry = ENTRY.get();
            if (!MEDIA_ID.equals(mediaId) || entry == null || !entry.getUploaderId().equals(uploaderId)) {
                throw new BusinessException(ErrorCode.NOT_FOUND);
            }
            if (entry.getTargetType() != null || ATTACHMENTS.containsKey(mediaId)) {
                throw new BusinessException(ErrorCode.MEDIA_IN_USE);
            }
            MEDIA_ABANDONED.set(true);
        }
    }

    private static void publishEntry(boolean linked) {
        publishEntry(linked, MediaUsage.POST_ATTACHMENT);
    }

    private static void publishEntry(boolean linked, MediaUsage usage) {
        var data = UploadMediaResultDto
            .of(MEDIA_ID, "photo.png", "image/png", PNG.length, usage, Instant.parse("2026-12-01T00:00:00Z"));
        ENTRY
            .set(
                new MediaAccessEntry(
                    data,
                    ACCOUNT_ID,
                    "post-image",
                    linked ? "POST" : null,
                    linked ? POST_ID : null,
                    null
                )
            );
    }

    @Test
    @DisplayName("직접 업로드 대역은 기본 구현을 대체하고 인증 필터는 각각 한 번만 등록된다")
    void registersOverridesAndAuthenticationFiltersOnce() {
        assertEquals(1, context.getBeansOfType(DirectUploadSessionPort.class).size());
        assertSame(DIRECT_SESSIONS, context.getBean(DirectUploadSessionPort.class));
        assertEquals(1, context.getBeansOfType(PresignDirectUploadPort.class).size());
        var filters = context.getBeansOfType(FilterRegistrationBean.class).values();
        assertEquals(1, filters.stream().filter(it -> it.getFilter() instanceof GatewayIdentityFilter).count());
        assertEquals(1, filters.stream().filter(it -> it.getFilter() instanceof GatewayPostAttachmentFilter).count());
    }

    @Test
    @DisplayName("신규 접수가 중지되면 인증된 직접 업로드 시작도 서명 없이 503으로 거절한다")
    void rejectsNewRequestsWhenAcceptanceIsPaused() throws Exception {
        try (var server = openMediaHttpServer(
            "--media.direct-upload.accept-new=false",
            "--media.security.internal-token-secret=" + GatewayTestToken.TEST_SECRET
        )) {
            var request = directUploadRequest("paused-upload", PNG.length);
            request.uri(serverUri(server).resolve("/api/media/uploads"));
            var result = send(authenticated(request));
            assertEquals(503, result.statusCode());
            assertEquals(
                "STORAGE_UNAVAILABLE",
                JsonMapper.builder().build().readTree(result.body()).path("code").asString()
            );
            assertNull(CANDIDATE_KEY.get());
        }
    }

    @Test
    @DisplayName("신규 접수 중단 중에도 기존 세션은 같은 키로 재발급하고 완료할 수 있다")
    void reissuesExistingSessionWhenAcceptanceIsPaused() throws Exception {
        String requestKey = "paused-issued";
        UUID uploadId = startDirectUpload(requestKey);
        String originalKey = CANDIDATE_KEY.get();
        try (var server = openMediaHttpServer(
            "--media.direct-upload.accept-new=false",
            "--media.security.internal-token-secret=" + GatewayTestToken.TEST_SECRET
        )) {
            var request = directUploadRequest(requestKey, PNG.length);
            request.uri(serverUri(server).resolve("/api/media/uploads"));
            var response = send(authenticated(request));
            assertEquals(200, response.statusCode(), response.body());
            var json = JsonMapper.builder().build();
            assertEquals(uploadId.toString(), json.readTree(response.body()).at("/data/uploadId").asString());
            assertEquals(originalKey, CANDIDATE_KEY.get());

            DIRECT_OBJECTS.put(originalKey, PNG);
            var complete = completeDirectUploadRequest(uploadId);
            complete.uri(serverUri(server).resolve("/api/media/uploads/" + uploadId + "/complete"));
            var completed = send(authenticated(complete));
            assertEquals(200, completed.statusCode(), completed.body());
            assertMediaDetail(completed.body(), "photo.png", "POST_ATTACHMENT");
        }
    }

    @Test
    @DisplayName("한 번 저장의 완료 응답과 재호출은 같은 ID와 파일 URL이며 서버 저장은 없다")
    void replaysSingleWriteHttpResultWithoutServerPut() throws Exception {
        try (var server = openMediaHttpServer(
            "--media.security.internal-token-secret=" + GatewayTestToken.TEST_SECRET
        )) {
            URI uploads = serverUri(server).resolve("/api/media/uploads");
            var request = directUploadRequest("single-write-http", PNG.length).uri(uploads);
            var started = send(authenticated(request));
            assertEquals(201, started.statusCode(), started.body());
            var json = JsonMapper.builder().build();
            UUID uploadId = UUID.fromString(json.readTree(started.body()).at("/data/uploadId").asString());
            DIRECT_OBJECTS.put(CANDIDATE_KEY.get(), PNG);

            URI complete = URI.create(uploads + "/" + uploadId + "/complete");
            for (int i = 0; i < 2; i++) {
                var response = send(authenticated(completeDirectUploadRequest(uploadId).uri(complete)));
                assertEquals(200, response.statusCode(), response.body());
                assertMediaDetail(response.body(), "photo.png", "POST_ATTACHMENT");
            }
            assertEquals(0, FINAL_WRITES.get());
            assertEquals(1, OBJECT_READS.get());
        }
    }

    @Test
    @DisplayName("회원 프로필 사진은 서버 재저장 없이 완료하고 동일 세션의 미디어 번호와 사용처를 유지한다")
    void completesProfileSingleWriteWithoutServerPut() throws Exception {
        try (var server = openMediaHttpServer(
            "--media.direct-upload.member-profile-enabled=true",
            "--media.security.internal-token-secret=" + GatewayTestToken.TEST_SECRET
        )) {
            var uploads = serverUri(server).resolve("/api/media/uploads");
            String requestKey = "single-write-profile";
            var start = send(
                authenticated(directUploadRequest(requestKey, PNG.length, MediaUsage.MEMBER_PROFILE).uri(uploads))
            );
            assertEquals(201, start.statusCode(), start.body());
            var json = JsonMapper.builder().build();
            UUID uploadId = UUID.fromString(json.readTree(start.body()).at("/data/uploadId").asString());

            var conflict = send(authenticated(directUploadRequest(requestKey, PNG.length).uri(uploads)));
            assertEquals(409, conflict.statusCode(), conflict.body());

            DIRECT_OBJECTS.put(CANDIDATE_KEY.get(), PNG);
            URI complete = URI.create(uploads + "/" + uploadId + "/complete");
            var first = send(authenticated(completeDirectUploadRequest(uploadId).uri(complete)));
            var replay = send(authenticated(completeDirectUploadRequest(uploadId).uri(complete)));
            assertEquals(200, first.statusCode(), first.body());
            assertEquals(200, replay.statusCode(), replay.body());
            assertMediaDetail(first.body(), "photo.png", "MEMBER_PROFILE");
            assertEquals(json.readTree(first.body()).path("data"), json.readTree(replay.body()).path("data"));
            assertEquals(0, FINAL_WRITES.get());
            assertEquals(1, OBJECT_READS.get());
        }
    }

    @Test
    @DisplayName("회원 사진 연결 요청은 회원 서비스 권한을 검증하고 동일 연결의 결과를 조회한다")
    void authorizesAndReadsProfileAttachment() throws Exception {
        publishEntry(false, MediaUsage.MEMBER_PROFILE);
        URI uri = serverUri(context).resolve("/api/internal/member-profiles/" + ACCOUNT_ID + "/photos/" + MEDIA_ID);
        String scope = "profile-photos:manage";
        String claims = boardServiceClaims("member-service", scope).replace("\"gateway\"", "\"member-service\"");
        byte[] memberKey = MEMBER_TEST_SECRET.getBytes(StandardCharsets.UTF_8);
        assertEquals(64, memberKey.length);
        String member = GatewayTestToken.sign(claims, "HS512", memberKey);
        String wrongKey = GatewayTestToken.sign(claims, "HS512", "x".repeat(64).getBytes(StandardCharsets.UTF_8));
        String wrongAlgorithm = GatewayTestToken.sign(claims, "HS256", memberKey);
        String gateway = boardServiceToken("member-service", scope);
        String board = boardServiceToken("board-service", "post-attachments:link");

        assertEquals(401, send(HttpRequest.newBuilder(uri).GET()).statusCode());
        var put = HttpRequest.BodyPublishers.noBody();
        assertEquals(401, send(HttpRequest.newBuilder(uri).header("X-Internal-Token", wrongKey).PUT(put)).statusCode());
        assertEquals(
            401,
            send(HttpRequest.newBuilder(uri).header("X-Internal-Token", wrongAlgorithm).GET()).statusCode()
        );
        assertEquals(401, send(HttpRequest.newBuilder(uri).header("X-Internal-Token", board).PUT(put)).statusCode());
        assertEquals(401, send(HttpRequest.newBuilder(uri).header("X-Internal-Token", gateway).PUT(put)).statusCode());
        String wrongScope = GatewayTestToken.sign(claims.replace(scope, "profiles:create"), "HS512", memberKey);
        assertEquals(
            403,
            send(HttpRequest.newBuilder(uri).header("X-Internal-Token", wrongScope).PUT(put)).statusCode()
        );
        String longClaims = boardServiceClaims("member-service", scope, 61)
            .replace("\"gateway\"", "\"member-service\"");
        String tooLong = GatewayTestToken.sign(longClaims, "HS512", memberKey);
        assertEquals(401, send(HttpRequest.newBuilder(uri).header("X-Internal-Token", tooLong).PUT(put)).statusCode());
        assertEquals(
            405,
            send(HttpRequest.newBuilder(uri).header("X-Internal-Token", member).method("HEAD", put)).statusCode()
        );
        var publicUri = serverUri(context).resolve("/api/media/" + MEDIA_ID + "/file");
        String account = ACCOUNT_ID.toString();
        Instant now = Instant.now();
        String wrongIssuer = GatewayTestToken
            .sign(GatewayTestToken.claims(account, account, "member-service", "media-service", now, 60), "HS256");
        String memberSignedGatewayToken = GatewayTestToken
            .sign(GatewayTestToken.claims(account, account, "gateway", "media-service", now, 60), "HS256", memberKey);
        for (String rejected : List.of(wrongIssuer, memberSignedGatewayToken)) {
            assertEquals(
                401,
                send(
                    HttpRequest
                        .newBuilder(publicUri)
                        .header("X-Account-Id", account)
                        .header("X-Internal-Token", rejected)
                        .GET()
                ).statusCode()
            );
        }
        assertEquals(404, send(HttpRequest.newBuilder(uri).header("X-Internal-Token", member).GET()).statusCode());

        var attached = send(HttpRequest.newBuilder(uri).header("X-Internal-Token", member).PUT(put));
        assertEquals(200, attached.statusCode(), attached.body());
        var json = new tools.jackson.databind.ObjectMapper();
        var envelope = json.readTree(attached.body());
        assertEquals(1, envelope.size());
        var data = envelope.path("data");
        assertEquals(MEDIA_ID.toString(), data.path("mediaId").asText());
        assertEquals("photo.png", data.path("fileName").asText());
        assertEquals("image/png", data.path("contentType").asText());
        assertEquals("/media-service/api/media/" + MEDIA_ID + "/file", data.path("fileUrl").asText());
        assertTrue(data.path("fileSize").isNumber());
        assertEquals(PROFILE_ATTACHMENT_ID.toString(), data.path("attachmentId").asText());
        assertEquals(6, data.size());

        var repeated = send(HttpRequest.newBuilder(uri).header("X-Internal-Token", member).PUT(put));
        assertEquals(200, repeated.statusCode(), repeated.body());
        assertEquals(data, json.readTree(repeated.body()).path("data"));

        var read = send(HttpRequest.newBuilder(uri).header("X-Internal-Token", member).GET());
        assertEquals(200, read.statusCode(), read.body());
        assertEquals(data, json.readTree(read.body()).path("data"));
    }

    @Test
    @DisplayName("게시글 첨부의 최초 요청과 동일 요청 재시도는 본문 없는 204를 반환한다")
    void attachesPostMediaAndRetriesTheSameRequest() throws Exception {
        publishEntry(false);
        String body = attachmentBody(MEDIA_ID, ACCOUNT_ID);
        for (int attempt = 0; attempt < 2; attempt++) {
            var response = send(
                attachmentRequest(serverUri(context), POST_ID, body)
                    .header("X-Internal-Token", boardServiceToken("board-service", "post-attachments:link"))
            );
            assertEquals(204, response.statusCode(), response.body());
            assertTrue(response.body().isEmpty());
        }
        assertEquals(Map.of(MEDIA_ID, POST_ID), ATTACHMENTS);
    }

    @Test
    @DisplayName("게시판 서비스 인증과 첨부 연결 권한을 모두 확인한 뒤에만 저장을 시도한다")
    void rejectsUnauthenticatedAndUnauthorizedAttachmentRequests() throws Exception {
        publishEntry(false);
        URI server = serverUri(context);
        String body = attachmentBody(MEDIA_ID, ACCOUNT_ID);
        String scope = "post-attachments:link";
        String claims = boardServiceClaims("board-service", scope);
        String valid = GatewayTestToken.sign(claims, "HS256");
        String anotherAudience = GatewayTestToken.sign(claims.replace("media-service", "member-service"), "HS256");
        String longLivedToken = GatewayTestToken.sign(boardServiceClaims("board-service", scope, 61), "HS256");
        for (var request : List
            .of(
                attachmentRequest(server, POST_ID, body).header("X-Account-Id", ACCOUNT_ID.toString()),
                attachmentRequest(server, POST_ID, body).header("X-Internal-Token", GatewayTestToken.forged(claims)),
                attachmentRequest(server, POST_ID, body).header("X-Internal-Token", anotherAudience),
                attachmentRequest(server, POST_ID, body).header("X-Internal-Token", longLivedToken),
                attachmentRequest(server, POST_ID, body)
                    .header("X-Internal-Token", valid)
                    .header("X-Internal-Token", valid)
            )) {
            var response = send(request);
            assertEquals(401, response.statusCode(), response.body());
        }
        String accountClaim = claims.replace("\"scope\":", "\"accountId\":\"" + ACCOUNT_ID + "\",\"scope\":");
        String arrayScopeClaim = claims.replace("\"" + scope + "\"", "[\"" + scope + "\"]");
        for (String token : List
            .of(
                boardServiceToken("auth-service", scope),
                boardServiceToken("board-service", "profiles:create"),
                GatewayTestToken.sign(accountClaim, "HS256"),
                GatewayTestToken.sign(arrayScopeClaim, "HS256"),
                GatewayTestToken.valid(ACCOUNT_ID.toString(), Instant.now())
            )) {
            var response = send(attachmentRequest(server, POST_ID, body).header("X-Internal-Token", token));
            assertEquals(403, response.statusCode(), response.body());
        }
        assertEquals(0, ATTACHMENT_ATTEMPTS.get());
        assertTrue(ATTACHMENTS.isEmpty());
    }

    @Test
    @DisplayName("인증 설정이 없으면 첨부 저장을 시도하지 않고 503을 반환한다")
    void rejectsAttachmentWhenServiceAuthenticationIsNotConfigured() throws Exception {
        publishEntry(false);
        try (var server = openMediaHttpServer("--media.security.internal-token-secret=")) {
            var response = send(
                attachmentRequest(serverUri(server), POST_ID, attachmentBody(MEDIA_ID, ACCOUNT_ID))
                    .header("X-Internal-Token", boardServiceToken("board-service", "post-attachments:link"))
            );
            assertEquals(503, response.statusCode(), response.body());
            assertEquals(0, ATTACHMENT_ATTEMPTS.get());
            assertTrue(ATTACHMENTS.isEmpty());
        }
    }

    @Test
    @DisplayName("첨부에 필요한 식별자 또는 JSON이 잘못되면 저장을 시도하지 않는다")
    void rejectsMalformedPostAttachmentRequests() throws Exception {
        publishEntry(false);
        URI server = serverUri(context);
        String token = boardServiceToken("board-service", "post-attachments:link");
        for (String body : List.of("{", "{}", "{\"mediaId\":\"invalid\",\"uploaderId\":\"" + ACCOUNT_ID + "\"}")) {
            var response = send(attachmentRequest(server, POST_ID, body).header("X-Internal-Token", token));
            assertEquals(400, response.statusCode(), response.body());
        }
        var invalidPost = attachmentRequest(server, POST_ID, attachmentBody(MEDIA_ID, ACCOUNT_ID))
            .uri(server.resolve("/api/internal/posts/invalid/attachments"))
            .header("X-Internal-Token", token);
        var response = send(invalidPost);
        assertEquals(400, response.statusCode(), response.body());
        assertEquals(0, ATTACHMENT_ATTEMPTS.get());
        assertTrue(ATTACHMENTS.isEmpty());
    }

    @Test
    @DisplayName("첨부 불가 파일은 404이며 다른 게시글에 이미 연결됐으면 409를 반환한다")
    void rejectsUnavailableMediaAndPreservesAnExistingPostAttachment() throws Exception {
        URI server = serverUri(context);
        String token = boardServiceToken("board-service", "post-attachments:link");
        String body = attachmentBody(MEDIA_ID, ACCOUNT_ID);
        var missing = send(attachmentRequest(server, POST_ID, body).header("X-Internal-Token", token));
        assertEquals(404, missing.statusCode(), missing.body());
        publishEntry(false, MediaUsage.PET_PROFILE);
        var wrongUsage = send(attachmentRequest(server, POST_ID, body).header("X-Internal-Token", token));
        assertEquals(404, wrongUsage.statusCode(), wrongUsage.body());
        publishEntry(false);
        var wrongOwner = send(
            attachmentRequest(server, POST_ID, attachmentBody(MEDIA_ID, UUID.randomUUID()))
                .header("X-Internal-Token", token)
        );
        assertEquals(404, wrongOwner.statusCode(), wrongOwner.body());
        assertTrue(ATTACHMENTS.isEmpty());

        var attached = send(attachmentRequest(server, POST_ID, body).header("X-Internal-Token", token));
        assertEquals(204, attached.statusCode(), attached.body());
        var conflict = send(attachmentRequest(server, UUID.randomUUID(), body).header("X-Internal-Token", token));
        assertEquals(409, conflict.statusCode(), conflict.body());
        assertTrue(conflict.body().contains("MEDIA_IN_USE"), conflict.body());
        assertEquals(Map.of(MEDIA_ID, POST_ID), ATTACHMENTS);
    }

    @Test
    @DisplayName("최종 목록 교체도 게시판 서비스 토큰과 기존 첨부 권한을 요구한다")
    void rejectsUnauthenticatedAndUnauthorizedAttachmentReplacement() throws Exception {
        String body = replacementBody("[]");
        URI server = serverUri(context);
        var missing = send(replacementRequest(server, POST_ID, body));
        var wrongScope = send(
            replacementRequest(server, POST_ID, body)
                .header("X-Internal-Token", boardServiceToken("board-service", "profiles:create"))
        );
        var wrongCaller = send(
            replacementRequest(server, POST_ID, body)
                .header("X-Internal-Token", boardServiceToken("member-service", "post-attachments:link"))
        );
        assertAll(
            () -> assertEquals(401, missing.statusCode(), missing.body()),
            () -> assertEquals(403, wrongScope.statusCode(), wrongScope.body()),
            () -> assertEquals(403, wrongCaller.statusCode(), wrongCaller.body())
        );
        assertEquals(0, ATTACHMENT_ATTEMPTS.get());
    }

    @Test
    @DisplayName("최종 목록의 누락, null, 중복, 잘못된 식별자와 최대 개수 초과를 거절한다")
    void rejectsMalformedAttachmentReplacementRequests() throws Exception {
        String token = boardServiceToken("board-service", "post-attachments:link");
        String mediaId = "\"" + MEDIA_ID + "\"";
        String duplicate = "[" + mediaId + ",\"" + MEDIA_ID.toString().toUpperCase(java.util.Locale.ROOT) + "\"]";
        String tooMany = java.util.stream.IntStream
            .range(0, 6)
            .mapToObj(index -> "\"" + new UUID(0, index) + "\"")
            .collect(java.util.stream.Collectors.joining(",", "[", "]"));
        for (String body : List
            .of(
                "{}",
                "{\"mediaIds\":[]}",
                "{\"uploaderId\":\"" + ACCOUNT_ID + "\"}",
                replacementBody("null"),
                replacementBody("[null]"),
                replacementBody("[\"invalid\"]"),
                replacementBody(duplicate),
                replacementBody(tooMany)
            )) {
            var response = send(
                replacementRequest(serverUri(context), POST_ID, body).header("X-Internal-Token", token)
            );
            assertEquals(400, response.statusCode(), body + " → " + response.body());
            assertEquals(
                "INVALID_UPLOAD_INPUT",
                JsonMapper.builder().build().readTree(response.body()).path("code").asString()
            );
        }
        assertEquals(0, ATTACHMENT_ATTEMPTS.get());
    }

    @Test
    @DisplayName("게시글 작업 키를 입력 포트에 전달하고 개수 초과와 키 충돌 응답을 구분한다")
    void forwardsKeyedPostOperationsAndMapsRejectedRequests() throws Exception {
        publishEntry(false);
        URI server = serverUri(context);
        String token = boardServiceToken("board-service", "post-attachments:link");
        var link = attachmentRequest(server, POST_ID, attachmentBody(MEDIA_ID, ACCOUNT_ID))
            .header("X-Internal-Token", token)
            .header("Idempotency-Key", "board-1");
        assertEquals(204, send(link).statusCode());
        assertEquals(Map.of(MEDIA_ID, POST_ID), ATTACHMENTS);
        for (int size : List.of(6, 5)) {
            String ids = java.util.stream.IntStream
                .range(0, size)
                .mapToObj(index -> "\"" + new UUID(0, index) + "\"")
                .collect(java.util.stream.Collectors.joining(",", "[", "]"));
            var response = send(
                replacementRequest(server, POST_ID, replacementBody(ids))
                    .header("X-Internal-Token", token)
                    .header("Idempotency-Key", "board-2")
            );
            assertEquals(size == 6 ? 400 : 409, response.statusCode(), response.body());
            assertEquals(
                size == 6 ? "INVALID_UPLOAD_INPUT" : "IDEMPOTENCY_CONFLICT",
                JsonMapper.builder().build().readTree(response.body()).path("code").asString()
            );
        }
        assertEquals(3, ATTACHMENT_ATTEMPTS.get());
        var retention = HttpRequest
            .newBuilder(server.resolve("/api/internal/posts/" + POST_ID + "/attachments/retention"))
            .header("X-Internal-Token", token)
            .header("Idempotency-Key", "board-3")
            .PUT(HttpRequest.BodyPublishers.noBody());
        assertEquals(204, send(retention).statusCode());
        assertEquals(POST_ID, RETAINED_POST.get());
    }

    @Test
    @DisplayName("원본 보관은 빈 목록 변경과 별개이며 게시판 서비스 인증이 필요하다")
    void requiresBoardServiceForRetention() throws Exception {
        URI uri = serverUri(context).resolve("/api/internal/posts/" + POST_ID + "/attachments/retention");
        HttpRequest.BodyPublisher body = HttpRequest.BodyPublishers.noBody();
        assertEquals(401, send(HttpRequest.newBuilder(uri).PUT(body)).statusCode());
        assertEquals(
            403,
            send(
                HttpRequest
                    .newBuilder(uri)
                    .header("X-Internal-Token", boardServiceToken("board-service", "profile-photos:manage"))
                    .PUT(body)
            ).statusCode()
        );
        assertNull(RETAINED_POST.get());

        var accepted = send(
            HttpRequest
                .newBuilder(uri)
                .header("X-Internal-Token", boardServiceToken("board-service", "post-attachments:link"))
                .PUT(body)
        );
        assertEquals(204, accepted.statusCode(), accepted.body());
        assertTrue(accepted.body().isEmpty());
        assertEquals(POST_ID, RETAINED_POST.get());
        assertEquals(0, ATTACHMENT_ATTEMPTS.get());
    }

    private static HttpRequest.Builder replacementRequest(URI server, UUID postId, String body) {
        return HttpRequest
            .newBuilder(server.resolve("/api/internal/posts/" + postId + "/attachments"))
            .timeout(Duration.ofSeconds(8))
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString(body));
    }

    private static String replacementBody(String mediaIdsJson) {
        return "{\"uploaderId\":\"" + ACCOUNT_ID + "\",\"mediaIds\":" + mediaIdsJson + "}";
    }

    private static String attachmentBody(UUID mediaId, UUID uploaderId) {
        return "{\"mediaId\":\"%s\",\"uploaderId\":\"%s\"}".formatted(mediaId, uploaderId);
    }

    @Test
    @DisplayName("소유자가 포기한 미디어의 게시글 첨부는 404이며 연결을 생성하지 않는다")
    void rejectsPostAttachmentAfterAbandonment() throws Exception {
        publishEntry(false);
        URI mediaDetail = URI.create(uploadUri + "/" + MEDIA_ID);
        var abandoned = send(authenticated(HttpRequest.newBuilder(mediaDetail).DELETE()));
        assertEquals(204, abandoned.statusCode(), abandoned.body());

        var request = attachmentRequest(serverUri(context), POST_ID, attachmentBody(MEDIA_ID, ACCOUNT_ID))
            .header("X-Internal-Token", boardServiceToken("board-service", "post-attachments:link"));
        var rejected = send(request);
        assertEquals(404, rejected.statusCode(), rejected.body());
        assertEquals("NOT_FOUND", JsonMapper.builder().build().readTree(rejected.body()).path("code").asString());
        assertTrue(ATTACHMENTS.isEmpty());
    }

    private static HttpRequest.Builder attachmentRequest(URI server, UUID postId, String body) {
        return HttpRequest
            .newBuilder(server.resolve("/api/internal/posts/" + postId + "/attachments"))
            .timeout(Duration.ofSeconds(8))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
    }

    private static String boardServiceToken(String caller, String scope) {
        return GatewayTestToken.sign(boardServiceClaims(caller, scope), "HS256");
    }

    private static String boardServiceClaims(String caller, String scope) {
        return boardServiceClaims(caller, scope, 60);
    }

    private static String boardServiceClaims(String caller, String scope, int lifetimeSeconds) {
        Instant now = Instant.now();
        return """
            {"iss":"gateway","aud":["media-service"],"sub":"%s","scope":"%s","iat":%d,"exp":%d,"jti":"%s"}
            """
            .formatted(
                caller,
                scope,
                now.getEpochSecond(),
                now.plusSeconds(lifetimeSeconds).getEpochSecond(),
                UUID.randomUUID()
            );
    }

    @Test
    @DisplayName("미연결 파일의 상세와 바이트는 업로더에게만 제공하고 포기는 204를 반환한다")
    void restrictsBothReadsToUploaderBeforeAttachment() throws Exception {
        publishEntry(false);
        URI detail = URI.create(uploadUri + "/" + MEDIA_ID);
        URI file = URI.create(detail + "/file");
        for (URI uri : List.of(detail, file)) {
            assertEquals(404, send(HttpRequest.newBuilder(uri)).statusCode());
            String other = UUID.randomUUID().toString();
            var request = HttpRequest
                .newBuilder(uri)
                .header("X-Account-Id", other)
                .header("X-Internal-Token", GatewayTestToken.valid(other, Instant.now()));
            assertEquals(404, send(request).statusCode());
        }
        assertEquals(0, OBJECT_READS.get());
        var metadata = send(authenticated(HttpRequest.newBuilder(detail)));
        assertEquals(200, metadata.statusCode());
        assertMediaDetail(metadata.body(), "photo.png", "POST_ATTACHMENT");
        assertTrue(
            JsonMapper.builder().build().readTree(metadata.body()).path("data").path("attachmentId").isMissingNode()
        );
        var objectClosed = new CountDownLatch(1);
        var closeCount = new AtomicInteger();
        OBJECT_CLOSED.set(() -> {
            closeCount.incrementAndGet();
            objectClosed.countDown();
        });
        var result = CLIENT
            .send(authenticated(HttpRequest.newBuilder(file)).build(), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, result.statusCode());
        assertArrayEquals(PNG, result.body());
        assertEquals("private, no-cache", result.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals("image/png", result.headers().firstValue("Content-Type").orElseThrow());
        assertTrue(result.headers().firstValue("Content-Disposition").orElseThrow().startsWith("inline"));
        assertTrue(objectClosed.await(5, TimeUnit.SECONDS), "미디어 스트림이 닫히지 않았습니다");
        assertEquals(1, closeCount.get());
        var abandoned = send(authenticated(HttpRequest.newBuilder(detail).DELETE()));
        assertEquals(204, abandoned.statusCode());
        assertTrue(abandoned.body().isEmpty());
    }

    @Test
    @DisplayName("공개 게시글이 숨겨지거나 권한 조회에 실패하면 이전 URL과 조건부 요청도 차단한다")
    void rechecksPostVisibilityBeforeOpeningOrRevalidating() throws Exception {
        publishEntry(true);
        URI detail = URI.create(uploadUri + "/" + MEDIA_ID);
        URI file = URI.create(detail + "/file");
        ACCESS.set(PostMediaAccess.PUBLIC);
        assertEquals(200, send(HttpRequest.newBuilder(detail)).statusCode());
        assertNull(POST_VIEWER.get());
        var first = send(HttpRequest.newBuilder(file));
        assertEquals(200, first.statusCode());
        assertEquals("no-cache", first.headers().firstValue("Cache-Control").orElseThrow());
        String etag = first.headers().firstValue("ETag").orElseThrow();
        assertEquals(304, send(HttpRequest.newBuilder(file).header("If-None-Match", etag)).statusCode());
        int opened = OBJECT_READS.get();
        ACCESS.set(PostMediaAccess.DENIED);
        for (URI uri : List.of(detail, file)) {
            assertEquals(
                404,
                send(authenticated(HttpRequest.newBuilder(uri)).header("If-None-Match", etag)).statusCode()
            );
        }
        ACCESS.set(null);
        assertEquals(ACCOUNT_ID, POST_VIEWER.get());
        for (URI uri : List.of(detail, file)) {
            assertEquals(503, send(HttpRequest.newBuilder(uri).header("If-None-Match", etag)).statusCode());
        }
        assertEquals(opened, OBJECT_READS.get());
    }

    @Test
    @DisplayName("비공개 글은 인증된 열람자에게 제공하고 MP4 구간 요청에는 전체 파일을 반환한다")
    void servesWholePrivateVideoWhenRangeRequested() throws Exception {
        var data = UploadMediaResultDto
            .of(
                MEDIA_ID,
                "clip.mp4",
                "video/mp4",
                MP4.length,
                MediaUsage.POST_ATTACHMENT,
                Instant.parse("2026-12-01T00:00:00Z")
            );
        ENTRY.set(new MediaAccessEntry(data, ACCOUNT_ID, "post-video", "POST", POST_ID, null));
        ACCESS.set(PostMediaAccess.PRIVATE);
        URI file = URI.create(uploadUri + "/" + MEDIA_ID + "/file");
        assertEquals(404, send(HttpRequest.newBuilder(file)).statusCode());
        var request = authenticated(HttpRequest.newBuilder(file)).header("Range", "bytes=0-1").build();
        var full = CLIENT.send(request, HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, full.statusCode());
        assertArrayEquals(MP4, full.body());
        assertEquals("video/mp4", full.headers().firstValue("Content-Type").orElseThrow());
        assertEquals("private, no-cache", full.headers().firstValue("Cache-Control").orElseThrow());
        assertTrue(full.headers().firstValue("Content-Range").isEmpty());
    }

    @Test
    @DisplayName("허용된 파일도 저장소 객체가 없거나 저장소가 응답할 수 없으면 오류를 반환한다")
    void failsFileReadsBeforeStreamingWhenObjectCannotBeOpened() throws Exception {
        publishEntry(false);
        URI file = URI.create(uploadUri + "/" + MEDIA_ID + "/file");
        OBJECT_FAILURE.set(StorageFailure.OBJECT_NOT_FOUND);
        assertEquals(404, send(authenticated(HttpRequest.newBuilder(file))).statusCode());
        OBJECT_FAILURE.set(StorageFailure.STORAGE_READ_ERROR);
        assertEquals(503, send(authenticated(HttpRequest.newBuilder(file))).statusCode());
    }

    @Test
    @DisplayName("첫 바이트를 읽기 전의 장애는 503이며 커밋 이후의 장애는 스트림을 닫고 전송을 중단한다")
    void closesOnReadFailuresBeforeAndAfterCommit() throws Exception {
        publishLargeFile();
        URI file = URI.create(uploadUri + "/" + MEDIA_ID + "/file");
        var firstRead = new InterruptedMediaStream(0, false);
        STREAM.set(firstRead);
        var before = send(authenticated(HttpRequest.newBuilder(file)));
        assertEquals(503, before.statusCode());
        assertTrue(before.body().contains("STORAGE_UNAVAILABLE"));
        assertTrue(firstRead.closed.await(5, TimeUnit.SECONDS));

        var lateRead = new InterruptedMediaStream(65536, false);
        STREAM.set(lateRead);
        var request = authenticated(HttpRequest.newBuilder(file)).timeout(Duration.ofSeconds(8)).build();
        var started = CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, started.statusCode());
        try (var body = started.body()) {
            assertEquals(0, body.read());
            assertThrows(IOException.class, body::readAllBytes);
        }
        assertTrue(lateRead.closed.await(5, TimeUnit.SECONDS));
    }

    @Test
    @DisplayName("클라이언트가 전송 도중 끊으면 서버가 저장소 입력을 닫는다")
    void closesWhenClientStopsReading() throws Exception {
        publishLargeFile();
        var source = new InterruptedMediaStream(65536, true);
        STREAM.set(source);
        URI file = URI.create(uploadUri + "/" + MEDIA_ID + "/file");
        var request = authenticated(HttpRequest.newBuilder(file)).timeout(Duration.ofSeconds(8)).build();
        var started = CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = started.body()) {
            assertEquals(200, started.statusCode());
            assertEquals(0, body.read());
        } finally {
            source.clientClosed.countDown();
        }
        assertTrue(source.closed.await(8, TimeUnit.SECONDS));
        assertTrue(source.sent < InterruptedMediaStream.SIZE);
    }

    private static void publishLargeFile() {
        var detail = UploadMediaResultDto
            .of(
                MEDIA_ID,
                "large.mp4",
                "video/mp4",
                InterruptedMediaStream.SIZE,
                MediaUsage.POST_ATTACHMENT,
                Instant.parse("2026-12-01T00:00:00Z")
            );
        ENTRY.set(new MediaAccessEntry(detail, ACCOUNT_ID, "post-video", null, null, null));
    }

    private static final class InterruptedMediaStream extends InputStream {
        private static final int SIZE = 50_000_000;
        private final int stopAt;
        private final boolean waitForDisconnect;
        private final CountDownLatch clientClosed = new CountDownLatch(1);
        private final CountDownLatch closed = new CountDownLatch(1);
        private int sent;

        InterruptedMediaStream(int stopAt, boolean waitForDisconnect) {
            this.stopAt = stopAt;
            this.waitForDisconnect = waitForDisconnect;
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            if (sent >= stopAt) {
                if (!waitForDisconnect) {
                    throw new IOException("test object read interrupted");
                }
                try {
                    if (!clientClosed.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("client did not disconnect");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
            }
            if (sent == SIZE) {
                return -1;
            }
            int count = Math.min(length, SIZE - sent);
            java.util.Arrays.fill(bytes, offset, offset + count, (byte) 0);
            sent += count;
            return count;
        }

        @Override
        public int read() throws IOException {
            return read(new byte[1], 0, 1) < 0 ? -1 : 0;
        }

        @Override
        public void close() {
            closed.countDown();
        }
    }

    @Test
    @DisplayName("신뢰된 계정의 multipart 요청에만 미디어 READY와 공개 파일 경로를 반환한다")
    void passesVerifiedUploaderAndReturnsReady() throws Exception {
        HttpResponse<String> result = send(authenticatedRequest(PNG));
        assertEquals(201, result.statusCode(), result.body());
        assertEquals("/media-service/api/media/" + MEDIA_ID, result.headers().firstValue("Location").orElseThrow());
        assertMediaDetail(result.body(), "test.png", "PET_PROFILE");
        assertNotNull(FORWARDED.get());
        assertAll(
            () -> assertEquals(ACCOUNT_ID, FORWARDED.get().getUploaderId()),
            () -> assertEquals(MediaUsage.PET_PROFILE, FORWARDED.get().getUsage()),
            () -> assertEquals("test.png", FORWARDED.get().getFileName()),
            () -> assertEquals("retry-key", FORWARDED.get().getIdempotencyKey())
        );
    }

    @Test
    @DisplayName("multipart 업로드 경로에 JSON을 보내면 400이며 저장을 요청하지 않는다")
    void rejectsJsonAtMultipartUploadPath() throws Exception {
        var request = HttpRequest
            .newBuilder(uploadUri)
            .timeout(Duration.ofSeconds(8))
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", "json-at-multipart-path")
            .POST(HttpRequest.BodyPublishers.ofString("{\"usage\":\"PET_PROFILE\",\"file\":\"example.png\"}"));

        var response = send(authenticated(request));
        assertEquals(400, response.statusCode(), response.body());
        var error = JsonMapper.builder().build().readTree(response.body());
        assertEquals("INVALID_UPLOAD_INPUT", error.path("code").asString());
        assertNull(FORWARDED.get());
    }

    @Test
    @DisplayName("인증된 직접 업로드를 시작하면 PUT 정보를 반환하고 같은 요청은 같은 업로드 ID를 반환한다")
    void startsDirectUploadAndKeepsIdOnRetry() throws Exception {
        String idempotencyKey = "direct-start-retry";
        var first = send(authenticated(directUploadRequest(idempotencyKey, PNG.length)));
        assertEquals(201, first.statusCode(), first.body());
        var mapper = JsonMapper.builder().build();
        var started = mapper.readTree(first.body()).path("data");
        String uploadId = started.path("uploadId").asString();
        assertEquals(uploadId, UUID.fromString(uploadId).toString());
        assertEquals("PUT", started.path("method").asString());
        assertTrue(URI.create(started.path("uploadUrl").asString()).isAbsolute());
        assertEquals("*", started.path("headers").path("If-None-Match").asString());

        var retry = send(authenticated(directUploadRequest(idempotencyKey, PNG.length)));
        assertEquals(200, retry.statusCode(), retry.body());
        assertEquals(uploadId, mapper.readTree(retry.body()).at("/data/uploadId").asString());

        var conflicting = send(authenticated(directUploadRequest(idempotencyKey, PNG.length + 1)));
        assertEquals(409, conflicting.statusCode(), conflicting.body());
    }

    @Test
    @DisplayName("직접 업로드 시작에 text/plain으로 JSON을 보내면 415이며 세션을 만들지 않는다")
    void rejectsPlainTextAtDirectUploadStart() throws Exception {
        String idempotencyKey = "direct-plain-text";
        var request = directUploadRequest(idempotencyKey, PNG.length).setHeader("Content-Type", "text/plain");

        var response = send(authenticated(request));
        assertEquals(415, response.statusCode(), response.body());
        var error = JsonMapper.builder().build().readTree(response.body());
        assertEquals("UNSUPPORTED_MEDIA_TYPE", error.path("code").asString());
        assertTrue(DIRECT_SESSIONS.findByRequest(ACCOUNT_ID, idempotencyKey).isEmpty());
        assertNull(CANDIDATE_KEY.get());
    }

    @Test
    @DisplayName("직접 업로드 시작은 vendor JSON을 처리하고 표준 JSON으로 재요청하면 같은 세션을 반환한다")
    void acceptsVendorJsonAtDirectUploadStart() throws Exception {
        String idempotencyKey = "direct-vendor-json";
        var vendorRequest = directUploadRequest(idempotencyKey, PNG.length)
            .setHeader("Content-Type", "application/vnd.louiekury.media+json");

        var first = send(authenticated(vendorRequest));
        assertEquals(201, first.statusCode(), first.body());
        var json = JsonMapper.builder().build();
        var started = json.readTree(first.body()).path("data");
        String uploadId = started.path("uploadId").asString();
        assertEquals(
            UUID.fromString(uploadId),
            DIRECT_SESSIONS.findByRequest(ACCOUNT_ID, idempotencyKey).orElseThrow().getId()
        );
        assertEquals("PUT", started.path("method").asString());

        var retry = send(authenticated(directUploadRequest(idempotencyKey, PNG.length)));
        assertEquals(200, retry.statusCode(), retry.body());
        assertEquals(uploadId, json.readTree(retry.body()).at("/data/uploadId").asString());
    }

    @Test
    @DisplayName("직접 업로드 시작에 인증이 없거나 전달한 계정 신원을 확인할 수 없으면 401을 반환한다")
    void requiresVerifiedGatewayIdentityForDirectUploadStart() throws Exception {
        String accountId = ACCOUNT_ID.toString();
        Instant now = Instant.now();
        String payload = GatewayTestToken.claims(accountId, accountId, "gateway", "media-service", now, 60);
        var requests = List
            .of(
                directUploadRequest("direct-anonymous", PNG.length),
                directUploadRequest("direct-header-only", PNG.length).header("X-Account-Id", accountId),
                directUploadRequest("direct-forged", PNG.length)
                    .header("X-Account-Id", accountId)
                    .header("X-Internal-Token", GatewayTestToken.forged(payload))
            );
        for (var request : requests) {
            var response = send(request);
            assertEquals(401, response.statusCode(), response.body());
        }
    }

    @Test
    @DisplayName("인증된 직접 업로드라도 요청 크기가 10,000,000바이트를 넘으면 413을 반환한다")
    void rejectsOversizedDirectUploadAtStart() throws Exception {
        var response = send(authenticated(directUploadRequest("direct-oversized", 10_000_001)));
        assertEquals(413, response.statusCode(), response.body());
        assertNull(CANDIDATE_KEY.get());
    }

    @Test
    @DisplayName("직접 업로드 완료는 소유자에게 READY를 반환하고 같은 세션 재시도에서 미디어 ID를 보존한다")
    void completesOwnedDirectUploadAndKeepsMediaIdOnRetry() throws Exception {
        UUID uploadId = startDirectUpload("direct-complete-owner");
        assertEquals(0, FINAL_WRITES.get());
        var missingCandidate = send(authenticated(completeDirectUploadRequest(uploadId)));
        assertEquals(409, missingCandidate.statusCode(), missingCandidate.body());
        assertEquals(0, FINAL_WRITES.get());
        DIRECT_OBJECTS.put(CANDIDATE_KEY.get(), PNG);

        var first = send(authenticated(completeDirectUploadRequest(uploadId)));
        assertEquals(200, first.statusCode(), first.body());
        assertMediaDetail(first.body(), "photo.png", "POST_ATTACHMENT");

        var repeated = send(authenticated(completeDirectUploadRequest(uploadId)));
        assertEquals(200, repeated.statusCode(), repeated.body());
        var mapper = JsonMapper.builder().build();
        assertEquals(mapper.readTree(first.body()).path("data"), mapper.readTree(repeated.body()).path("data"));
        assertEquals(0, FINAL_WRITES.get());
    }

    @Test
    @DisplayName("업로드한 파일의 DB 등록이 실패하고 세션이 만료되면 복구하지 않고 410을 반환한다")
    void rejectsExpiredSessionAfterUncommittedPublication() throws Exception {
        UUID uploadId = startDirectUpload("direct-uncommitted");
        String candidate = CANDIDATE_KEY.get();
        DIRECT_OBJECTS.put(candidate, PNG);
        FAIL_PUBLICATION.set(true);

        var interrupted = send(authenticated(completeDirectUploadRequest(uploadId)));
        assertEquals(503, interrupted.statusCode(), interrupted.body());
        assertEquals(0, FINAL_WRITES.get());
        assertNull(DIRECT_RESULTS.get(uploadId));
        DIRECT_SESSIONS.expireWithStaleLease(uploadId);
        DIRECT_OBJECTS.remove(candidate);
        int readsBeforeRetry = OBJECT_READS.get();

        var expired = send(authenticated(completeDirectUploadRequest(uploadId)));
        assertEquals(410, expired.statusCode(), expired.body());
        assertEquals(readsBeforeRetry, OBJECT_READS.get());
        assertEquals(0, FINAL_WRITES.get());
    }

    @Test
    @DisplayName("직접 업로드 완료는 인증을 요구하고 다른 소유자의 세션을 없는 세션처럼 처리한다")
    void concealsForeignDirectUploadSessions() throws Exception {
        UUID uploadId = startDirectUpload("direct-complete-private");
        UUID foreignAccount = UUID.fromString("acace06b-387e-4046-a941-433b958e0802");

        var anonymous = send(completeDirectUploadRequest(uploadId));
        assertEquals(401, anonymous.statusCode(), anonymous.body());

        var foreign = send(authenticated(completeDirectUploadRequest(uploadId), foreignAccount));
        assertEquals(404, foreign.statusCode(), foreign.body());
        var missing = send(authenticated(completeDirectUploadRequest(UUID.randomUUID()), foreignAccount));
        assertEquals(404, missing.statusCode(), missing.body());
        var mapper = JsonMapper.builder().build();
        assertEquals(mapper.readTree(missing.body()), mapper.readTree(foreign.body()));
        assertEquals(0, OBJECT_READS.get());
        assertEquals(0, FINAL_WRITES.get());
    }

    private static void assertMediaDetail(String body, String fileName, String usage) {
        var json = JsonMapper.builder().build();
        var expected = json.createObjectNode();
        expected
            .putObject("data")
            .put("mediaId", MEDIA_ID.toString())
            .put("fileName", fileName)
            .put("contentType", "image/png")
            .put("fileSize", PNG.length)
            .put("fileUrl", "/media-service/api/media/" + MEDIA_ID + "/file")
            .put("usage", usage)
            .put("status", "READY")
            .put("createdAt", "2026-12-01T00:00:00Z");
        assertEquals(expected, json.readTree(body));
    }

    @Test
    @DisplayName("활성 프로필 없이 OpenAPI 문서와 Bearer 인증 정보가 제공된다")
    void servesOpenApiWithBearerSecurityWithoutActiveProfile() throws Exception {
        try (var server = openMediaHttpServer("--spring.profiles.active=")) {
            assertEquals(0, server.getEnvironment().getActiveProfiles().length);
            URI baseUri = serverUri(server);
            var response = send(HttpRequest.newBuilder(baseUri.resolve("/api/docs")));
            assertEquals(200, response.statusCode());
            var spec = JsonMapper.builder().build().readTree(response.body());
            var bearerAuth = spec.at("/components/securitySchemes/bearerAuth");
            assertEquals("http", bearerAuth.path("type").asString());
            assertEquals("bearer", bearerAuth.path("scheme").asString());
            assertEquals("JWT", bearerAuth.path("bearerFormat").asString());
            assertTrue(spec.at("/paths/~1api~1media/post/security/0").has("bearerAuth"));
            var readSecurity = spec.at("/paths/~1api~1media~1{mediaId}/get/security");
            assertEquals(2, readSecurity.size());
            assertTrue(readSecurity.path(0).has("bearerAuth"));
            assertTrue(readSecurity.path(1).isObject() && readSecurity.path(1).isEmpty());
            assertEquals(404, send(HttpRequest.newBuilder(baseUri.resolve("/swagger-ui/index.html"))).statusCode());
        }
    }

    @Test
    @DisplayName("OpenAPI 문서를 명시적으로 끄면 API 문서 경로가 열리지 않는다")
    void doesNotServeOpenApiWhenDisabled() throws Exception {
        try (var server = openMediaHttpServer("--springdoc.api-docs.enabled=false")) {
            var response = send(HttpRequest.newBuilder(serverUri(server).resolve("/api/docs")));
            assertEquals(404, response.statusCode());
        }
    }

    @Test
    @DisplayName("개발 OpenAPI에서 multipart 요청과 업로드·상세 조회의 응답 스키마를 유지한다")
    void usesPublishedDetailSchemaForUploadAndRead() throws Exception {
        assertEquals(200, send(HttpRequest.newBuilder(uploadUri.resolve("/swagger-ui/index.html"))).statusCode());
        var response = send(HttpRequest.newBuilder(uploadUri.resolve("/api/docs")));
        assertEquals(200, response.statusCode());
        var spec = JsonMapper.builder().build().readTree(response.body());
        assertEquals("upload-media-controller", spec.at("/paths/~1api~1media/post/tags/0").asString());
        var uploadBody = spec.at("/paths/~1api~1media/post/requestBody");
        assertTrue(uploadBody.path("required").asBoolean());
        assertEquals(
            "#/components/schemas/MediaUploadParts",
            uploadBody.at("/content/multipart~1form-data/schema/$ref").asString()
        );
        var parts = spec.at("/components/schemas/MediaUploadParts");
        var required = parts.path("required");
        assertEquals(2, required.size());
        assertTrue(
            List.of(required.path(0).asString(), required.path(1).asString()).containsAll(List.of("file", "usage"))
        );
        assertEquals("binary", parts.at("/properties/file/format").asString());
        String wrapper = "#/components/schemas/ApiResponseMediaDetailResponse";
        for (String operation : List.of("/paths/~1api~1media/post", "/paths/~1api~1media~1{mediaId}/get")) {
            var responses = spec.at(operation).path("responses");
            var success = responses.has("201") ? responses.get("201") : responses.path("200");
            var content = success.path("content");
            assertTrue(content.size() > 0, operation);
            for (var mediaType : content) {
                assertEquals(wrapper, mediaType.at("/schema/$ref").asString(), operation);
            }
        }
        assertEquals(
            "#/components/schemas/MediaDetailResponse",
            spec.at("/components/schemas/ApiResponseMediaDetailResponse/properties/data/$ref").asString()
        );
        assertEquals(8, spec.at("/components/schemas/MediaDetailResponse/properties").size());
    }

    @Test
    @DisplayName("짧은 파일의 긴 유니코드 이름을 multipart 요청에서 원본 그대로 전달한다")
    void forwardsLongUnicodeFileNames() throws Exception {
        for (String fileName : List.of("한".repeat(160) + ".png", "😀".repeat(251) + ".png")) {
            FORWARDED.set(null);
            HttpResponse<String> result = send(authenticated(request(PNG, fileName, "", "PET_PROFILE")));
            assertEquals(201, result.statusCode(), result.body());
            assertNotNull(FORWARDED.get());
            assertEquals(fileName, FORWARDED.get().getFileName());
        }
    }

    @Test
    @DisplayName("계정 헤더만 보냈거나 토큰을 위조했거나 계정 헤더를 중복 전송하면 업로드를 거부한다")
    void blocksUntrustedAndDuplicateHttpIdentity() throws Exception {
        String accountId = ACCOUNT_ID.toString();
        Instant now = Instant.now();
        String payload = GatewayTestToken.claims(accountId, accountId, "gateway", "media-service", now, 60);
        var attempts = List
            .of(
                request(PNG).header("X-Account-Id", accountId),
                request(PNG).header("X-Internal-Token", GatewayTestToken.valid(accountId, now)),
                request(PNG)
                    .header("X-Account-Id", accountId)
                    .header("X-Internal-Token", GatewayTestToken.forged(payload)),
                authenticatedRequest(PNG).header("X-Account-Id", UUID.randomUUID().toString()),
                authenticatedRequest(PNG).header("X-Internal-Token", GatewayTestToken.valid(accountId, now)),
                authenticatedRequest(PNG).header("X-Account-Id", accountId),
                request(PNG)
                    .header("X-Account-Id", accountId)
                    .header("X-Internal-Token", "Bearer " + GatewayTestToken.valid(accountId, now))
            );
        for (HttpRequest.Builder attempt : attempts) {
            HttpResponse<String> result = send(attempt);
            assertEquals(401, result.statusCode(), result.body());
            assertTrue(result.body().contains("UNAUTHORIZED"), result.body());
            assertNull(FORWARDED.get());
        }
    }

    @Test
    @DisplayName("인증을 통과한 요청이라도 multipart 파일 크기 제한을 넘으면 저장을 시작하지 않는다")
    void rejectsMultipartOverLimitBeforeUpload() throws Exception {
        HttpResponse<String> result = send(authenticatedRequest(new byte[1200]));
        assertEquals(413, result.statusCode(), result.body());
        assertTrue(result.body().contains("FILE_TOO_LARGE"), result.body());
        assertNull(FORWARDED.get());
    }

    @Test
    @DisplayName("usage는 짧은 텍스트 필드여야 하며 큰 필드나 파일이면 업로드하지 않는다")
    void rejectsUploadBeforeReadingOversizedOrFileUsage() throws Exception {
        var attempts = List
            .of(
                authenticated(request(PNG, "; filename=\"usage.txt\"", "PET_PROFILE")),
                authenticated(request(PNG, "; filename=\"\"", "PET_PROFILE")),
                authenticated(request(PNG, "", "P".repeat(1000)))
            );
        for (HttpRequest.Builder attempt : attempts) {
            HttpResponse<String> result = send(attempt);
            assertEquals(400, result.statusCode(), result.body());
            assertNull(FORWARDED.get());
        }
    }

    @Test
    @DisplayName("포기는 인증이 필수이고 조회도 불완전한 신원으로는 접근할 수 없다")
    void requiresVerifiedIdentityForAbandonAndRejectsPartialReaderIdentity() throws Exception {
        URI detail = URI.create(uploadUri + "/" + MEDIA_ID);
        URI file = URI.create(detail + "/file");
        for (var request : List
            .of(
                HttpRequest.newBuilder(detail).DELETE(),
                HttpRequest.newBuilder(detail).GET().header("X-Account-Id", ACCOUNT_ID.toString()),
                HttpRequest.newBuilder(file).GET().header("X-Account-Id", ACCOUNT_ID.toString())
            )) {
            HttpResponse<String> result = send(request);
            assertEquals(401, result.statusCode(), result.body());
            assertTrue(result.body().contains("UNAUTHORIZED"), result.body());
        }
    }

    private static HttpRequest.Builder authenticatedRequest(byte[] file) throws IOException {
        return authenticated(request(file));
    }

    private static HttpRequest.Builder directUploadRequest(String idempotencyKey, int fileSize) {
        return directUploadRequest(idempotencyKey, fileSize, MediaUsage.POST_ATTACHMENT);
    }

    private static HttpRequest.Builder directUploadRequest(String idempotencyKey, int fileSize, MediaUsage usage) {
        var request = JsonMapper
            .builder()
            .build()
            .createObjectNode()
            .put("usage", usage.name())
            .put("fileName", "photo.png")
            .put("contentType", "image/png")
            .put("fileSize", fileSize);
        return HttpRequest
            .newBuilder(URI.create(uploadUri + "/uploads"))
            .timeout(Duration.ofSeconds(8))
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", idempotencyKey)
            .POST(HttpRequest.BodyPublishers.ofString(request.toString()));
    }

    private static UUID startDirectUpload(String idempotencyKey) throws IOException, InterruptedException {
        var response = send(authenticated(directUploadRequest(idempotencyKey, PNG.length)));
        assertEquals(201, response.statusCode(), response.body());
        var json = JsonMapper.builder().build().readTree(response.body());
        return UUID.fromString(json.at("/data/uploadId").asString());
    }

    private static HttpRequest.Builder completeDirectUploadRequest(UUID uploadId) {
        return HttpRequest
            .newBuilder(URI.create(uploadUri + "/uploads/" + uploadId + "/complete"))
            .timeout(Duration.ofSeconds(8))
            .POST(HttpRequest.BodyPublishers.noBody());
    }

    private static HttpRequest.Builder authenticated(HttpRequest.Builder request) {
        return authenticated(request, ACCOUNT_ID);
    }

    private static HttpRequest.Builder authenticated(HttpRequest.Builder request, UUID account) {
        String accountId = account.toString();
        return request
            .header("X-Account-Id", accountId)
            .header("X-Internal-Token", GatewayTestToken.valid(accountId, Instant.now()));
    }

    private static HttpRequest.Builder request(byte[] file) throws IOException {
        return request(file, "", "PET_PROFILE");
    }

    private static HttpRequest.Builder request(byte[] file, String usageDisposition, String usage) throws IOException {
        return request(file, "test.png", usageDisposition, usage);
    }

    private static HttpRequest.Builder request(byte[] file, String fileName, String usageDisposition, String usage)
        throws IOException {
        var body = new ByteArrayOutputStream();
        body
            .writeBytes(
                ("--" + BOUNDARY + "\r\n" + "Content-Disposition: form-data; name=\"usage\"" + usageDisposition
                    + "\r\n\r\n" + usage + "\r\n" + "--" + BOUNDARY + "\r\n"
                    + "Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\n"
                    + "Content-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8)
            );
        body.writeBytes(file);
        body.writeBytes(("\r\n--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return HttpRequest
            .newBuilder(uploadUri)
            .timeout(Duration.ofSeconds(8))
            .header("Content-Type", "multipart/form-data; boundary=" + BOUNDARY)
            .header("Idempotency-Key", "retry-key")
            .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
    }

    private static HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}

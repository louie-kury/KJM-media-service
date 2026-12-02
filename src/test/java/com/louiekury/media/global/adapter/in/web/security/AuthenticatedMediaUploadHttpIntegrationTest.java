package com.louiekury.media.global.adapter.in.web.security;

import com.louiekury.media.MediaApplication;
import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.storage.application.port.out.GetMediaObjectPort;
import com.louiekury.media.upload.application.model.MediaAccessEntry;
import com.louiekury.media.upload.application.model.PostMediaAccess;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaRequestDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.out.GetPostMediaAccessPort;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import com.louiekury.media.upload.application.uploadmedia.UploadMediaUseCase;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthenticatedMediaUploadHttpIntegrationTest {
    private static final UUID ACCOUNT_ID = UUID.fromString("bba06f5a-c858-40c3-acd3-6db40831cd48");
    private static final UUID MEDIA_ID = UUID.fromString("ffe25d38-098b-4aae-9680-c92078d3df88");
    private static final String BOUNDARY = "test-multipart-boundary";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 1, 2};
    private static final byte[] MP4 = {0, 0, 0, 20, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 0, 0, 'i', 's', 'o',
            'm'};
    private static final AtomicReference<UploadMediaRequestDto> FORWARDED = new AtomicReference<>();
    private static final AtomicReference<MediaAccessEntry> ENTRY = new AtomicReference<>();
    private static final AtomicReference<PostMediaAccess> ACCESS = new AtomicReference<>();
    private static final AtomicInteger OBJECT_READS = new AtomicInteger();
    private static final AtomicInteger OBJECT_CLOSES = new AtomicInteger();
    private static final AtomicReference<StorageFailure> OBJECT_FAILURE = new AtomicReference<>();
    private static final AtomicReference<UUID> POST_VIEWER = new AtomicReference<>();
    private static final AtomicReference<InputStream> STREAM = new AtomicReference<>();
    private static final UUID POST_ID = UUID.fromString("00000000-0000-4000-8000-000000000035");
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private static ConfigurableApplicationContext context;
    private static URI uploadUri;

    @BeforeAll
    static void startMediaHttpServer() {
        context = new SpringApplicationBuilder(MediaApplication.class).initializers(app -> {
            var registry = (BeanDefinitionRegistry) app.getBeanFactory();
            primary(registry, MediaAccessStorePort.class, ReadStore::new);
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
                byte[] content = switch (key) {
                    case "post-image" -> PNG;
                    case "post-video" -> MP4;
                    default -> throw new AssertionError("unknown object");
                };
                return new ByteArrayInputStream(content) {
                    @Override
                    public void close() throws IOException {
                        OBJECT_CLOSES.incrementAndGet();
                        super.close();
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
        })
            .web(WebApplicationType.SERVLET)
            .run(
                "--spring.profiles.active=dev",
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
                "--media.security.internal-token-secret=" + GatewayTestToken.ENCODED_SECRET
            );
        uploadUri = URI
            .create("http://127.0.0.1:" + context.getEnvironment().getProperty("local.server.port") + "/api/media");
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
        OBJECT_READS.set(0);
        OBJECT_CLOSES.set(0);
        OBJECT_FAILURE.set(null);
        POST_VIEWER.set(null);
        STREAM.set(null);
    }

    private static <T> void primary(BeanDefinitionRegistry registry, Class<T> type, Supplier<T> instance) {
        var bean = new RootBeanDefinition(type, instance);
        bean.setPrimary(true);
        registry.registerBeanDefinition("test" + type.getSimpleName(), bean);
    }

    private static final class ReadStore implements MediaAccessStorePort {
        @Override
        public Optional<MediaAccessEntry> find(UUID id) {
            return MEDIA_ID.equals(id) ? Optional.ofNullable(ENTRY.get()) : Optional.empty();
        }

        @Override
        public void attachPost(UUID mediaId, UUID uploaderId, UUID postId) {
            throw new AssertionError("unexpected connection");
        }

        @Override
        public void abandon(UUID mediaId, UUID uploaderId) {
            assertEquals(MEDIA_ID, mediaId);
            assertEquals(ACCOUNT_ID, uploaderId);
        }
    }

    private static void publishEntry(boolean linked) {
        var data = UploadMediaResultDto
            .of(
                MEDIA_ID,
                "photo.png",
                "image/png",
                PNG.length,
                MediaUsage.POST_ATTACHMENT,
                Instant.parse("2026-12-01T00:00:00Z")
            );
        ENTRY
            .set(new MediaAccessEntry(data, ACCOUNT_ID, "post-image", linked ? "POST" : null, linked ? POST_ID : null));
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
        var result = CLIENT
            .send(authenticated(HttpRequest.newBuilder(file)).build(), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, result.statusCode());
        assertArrayEquals(PNG, result.body());
        assertEquals("private, no-cache", result.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals("image/png", result.headers().firstValue("Content-Type").orElseThrow());
        assertTrue(result.headers().firstValue("Content-Disposition").orElseThrow().startsWith("inline"));
        assertEquals(1, OBJECT_CLOSES.get());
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
        ENTRY.set(new MediaAccessEntry(data, ACCOUNT_ID, "post-video", "POST", POST_ID));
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
        ENTRY.set(new MediaAccessEntry(detail, ACCOUNT_ID, "post-video", null, null));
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
    @DisplayName("개발 OpenAPI에서 multipart 요청과 업로드·상세 조회의 응답 스키마를 유지한다")
    void usesPublishedDetailSchemaForUploadAndRead() throws Exception {
        var response = send(HttpRequest.newBuilder(uploadUri.resolve("/v3/api-docs")));
        assertEquals(200, response.statusCode());
        var spec = JsonMapper.builder().build().readTree(response.body());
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
                authenticatedRequest(PNG).header("X-Internal-Token", GatewayTestToken.valid(accountId, now))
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

    private static HttpRequest.Builder authenticated(HttpRequest.Builder request) {
        String accountId = ACCOUNT_ID.toString();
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

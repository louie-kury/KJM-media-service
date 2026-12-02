package com.louiekury.media.global.adapter.in.web.security;

import com.louiekury.media.MediaApplication;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.application.uploadmedia.UploadMediaCommand;
import com.louiekury.media.upload.application.uploadmedia.UploadMediaResult;
import com.louiekury.media.upload.application.uploadmedia.UploadMediaUseCase;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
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

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthenticatedMediaUploadHttpIntegrationTest {
    private static final UUID ACCOUNT_ID = UUID.fromString("bba06f5a-c858-40c3-acd3-6db40831cd48");
    private static final UUID MEDIA_ID = UUID.fromString("ffe25d38-098b-4aae-9680-c92078d3df88");
    private static final String BOUNDARY = "test-multipart-boundary";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 1, 2};
    private static final AtomicReference<UploadMediaCommand> FORWARDED = new AtomicReference<>();
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private static ConfigurableApplicationContext context;
    private static URI uploadUri;

    @BeforeAll
    static void startMediaHttpServer() {
        context = new SpringApplicationBuilder(MediaApplication.class).initializers(app -> {
            var registry = (BeanDefinitionRegistry) app.getBeanFactory();
            var stub = new RootBeanDefinition(UploadMediaUseCase.class, () -> (UploadMediaUseCase) command -> {
                FORWARDED.set(command);
                return UploadMediaResult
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
    }

    @Test
    @DisplayName("신뢰된 계정의 multipart 요청에만 미디어 READY와 공개 파일 경로를 반환한다")
    void passesVerifiedUploaderAndReturnsReady() throws Exception {
        HttpResponse<String> result = send(authenticatedRequest(PNG));
        assertEquals(201, result.statusCode(), result.body());
        assertTrue(result.body().contains(MEDIA_ID.toString()), result.body());
        assertTrue(result.body().contains("READY"), result.body());
        assertTrue(result.body().contains("/media-service/api/media/" + MEDIA_ID + "/file"), result.body());
        assertNotNull(FORWARDED.get());
        assertAll(
            () -> assertEquals(ACCOUNT_ID, FORWARDED.get().getUploaderId()),
            () -> assertEquals(MediaUsage.PET_PROFILE, FORWARDED.get().getUsage()),
            () -> assertEquals("test.png", FORWARDED.get().getFileName()),
            () -> assertEquals("retry-key", FORWARDED.get().getIdempotencyKey())
        );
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

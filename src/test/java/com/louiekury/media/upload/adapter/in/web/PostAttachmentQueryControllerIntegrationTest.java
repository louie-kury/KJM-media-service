package com.louiekury.media.upload.adapter.in.web;

import com.louiekury.media.MediaApplication;
import com.louiekury.media.upload.application.port.in.dto.PostAttachmentResultDto;
import com.louiekury.media.upload.application.port.out.FindPostAttachmentsPort;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class PostAttachmentQueryControllerIntegrationTest {
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final AtomicReference<FindPostAttachmentsPort> QUERY = new AtomicReference<>();
    private static final ConcurrentHashMap<String, Integer> BOARD_STATUSES = new ConcurrentHashMap<>();
    private static HttpServer board;
    private static ConfigurableApplicationContext context;
    private static String endpoint;

    @BeforeAll
    static void startServer() throws Exception {
        board = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        board.createContext("/api/posts/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String postId = path.substring(path.lastIndexOf('/') + 1);
            exchange.sendResponseHeaders(BOARD_STATUSES.getOrDefault(postId, 200), -1);
            exchange.close();
        });
        board.start();

        FindPostAttachmentsPort stub = ids -> QUERY.get().findPostAttachments(ids);
        var server = new SpringApplicationBuilder(MediaApplication.class).initializers(app -> {
            var registry = (BeanDefinitionRegistry) app.getBeanFactory();
            var definition = new RootBeanDefinition(FindPostAttachmentsPort.class, () -> stub);
            definition.setPrimary(true);
            registry.registerBeanDefinition("testAttachmentQuery", definition);
        });
        context = server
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
                "--media.board-base-url=http://127.0.0.1:" + board.getAddress().getPort(),
                "--media.s3.bucket=test-bucket",
                "--media.s3.region=ap-northeast-2"
            );
        String port = context.getEnvironment().getRequiredProperty("local.server.port");
        endpoint = "http://127.0.0.1:" + port + "/api/media/attachments";
    }

    @AfterAll
    static void closeServer() {
        if (context != null) {
            context.close();
        }
        if (board != null) {
            board.stop(0);
        }
    }

    @BeforeEach
    void resetBoardResponses() {
        BOARD_STATUSES.clear();
    }

    @Test
    @DisplayName("게시글 한 개의 조회 결과가 없으면 200과 빈 배열을 반환한다")
    void returnsEmptyArrayForSinglePostWithoutVisibleAttachments() throws Exception {
        String post = UUID.randomUUID().toString();
        QUERY.set(ids -> {
            assertEquals(List.of(post), ids);
            return List.of();
        });
        assertEquals(JSON.readTree("{\"data\":[]}"), get("POST", post, 200));
    }

    @Test
    @DisplayName("게시글 50개를 요청하면 첨부의 식별자와 정렬 순서를 그대로 반환한다")
    void preservesAttachmentFieldsAndOrderAtUpperBound() throws Exception {
        var posts = Stream.generate(UUID::randomUUID).limit(50).map(UUID::toString).toList();
        var first = new PostAttachmentResultDto(posts.get(49), UUID.randomUUID().toString(), 4);
        var second = new PostAttachmentResultDto(posts.get(0), UUID.randomUUID().toString(), 9);
        QUERY.set(ids -> {
            assertEquals(posts, ids);
            return List.of(first, second);
        });
        var data = get("POST", String.join(",", posts), 200).path("data");
        assertTrue(data.isArray());
        assertEquals(2, data.size());
        assertItem(first, data.get(0));
        assertItem(second, data.get(1));
    }

    @Test
    @DisplayName("빈 값이나 잘못된 UUID, 51개 또는 다른 유형은 조회 전에 400으로 거절한다")
    void rejectsInvalidInputBeforeLookup() throws Exception {
        QUERY.set(ids -> fail("잘못된 입력이 조회 포트에 전달되었습니다."));
        String post = UUID.randomUUID().toString();
        String tooMany = String.join(",", Collections.nCopies(51, post));
        for (String value : List.of("", "  ", "bad", post + ",bad", tooMany)) {
            assertEquals("INVALID_UPLOAD_INPUT", get("POST", value, 400).path("code").asString());
        }
        assertEquals("INVALID_UPLOAD_INPUT", get("PET", post, 400).path("code").asString());
    }

    @Test
    @DisplayName("게시판 장애나 시간 초과로 권한을 확인할 수 없으면 첨부 없이 503을 반환한다")
    void rejectsUnavailableAccessWithoutAttachmentData() throws Exception {
        String visible = UUID.randomUUID().toString();
        String unavailable = UUID.randomUUID().toString();
        QUERY
            .set(
                ids -> List
                    .of(
                        new PostAttachmentResultDto(visible, UUID.randomUUID().toString(), 1),
                        new PostAttachmentResultDto(unavailable, UUID.randomUUID().toString(), 2)
                    )
            );
        BOARD_STATUSES.put(unavailable, 500);
        var error = get("POST", visible + "," + unavailable, 503);
        assertEquals("MEDIA_ACCESS_UNAVAILABLE", error.path("code").asString());
        assertTrue(error.path("message").isString());
        assertEquals(2, error.size());
    }

    @Test
    @DisplayName("Board 404인 글을 숨기고 공개 글의 첨부 순서를 유지한다")
    void hidesPostWhenBoardRespondsNotFound() throws Exception {
        String visible = UUID.randomUUID().toString();
        String hidden = UUID.randomUUID().toString();
        var first = new PostAttachmentResultDto(visible, UUID.randomUUID().toString(), 1);
        var hiddenItem = new PostAttachmentResultDto(hidden, UUID.randomUUID().toString(), 2);
        var second = new PostAttachmentResultDto(visible, UUID.randomUUID().toString(), 3);
        QUERY.set(ids -> List.of(first, hiddenItem, second));
        BOARD_STATUSES.put(hidden, 404);

        var visibleData = get("POST", visible + "," + hidden, 200).path("data");
        assertEquals(2, visibleData.size());
        assertItem(first, visibleData.get(0));
        assertItem(second, visibleData.get(1));
    }

    private static void assertItem(PostAttachmentResultDto expected, JsonNode actual) {
        assertEquals(3, actual.size());
        assertEquals(expected.getTargetUuid(), actual.path("targetUuid").asString());
        assertEquals(expected.getMediaId(), actual.path("mediaId").asString());
        assertTrue(actual.path("sortOrder").isIntegralNumber());
        assertEquals(expected.getSortOrder(), actual.path("sortOrder").asLong());
    }

    private static JsonNode get(String type, String ids, int status) throws Exception {
        String query = "?targetType=" + type + "&targetUuid=" + URLEncoder.encode(ids, StandardCharsets.UTF_8);
        var request = HttpRequest.newBuilder(URI.create(endpoint + query)).timeout(Duration.ofSeconds(8)).GET().build();
        var response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), response.body());
        assertTrue(response.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"));
        return JSON.readTree(response.body());
    }
}

package com.louiekury.media.upload.adapter.out.board;

import com.louiekury.media.upload.application.model.PostMediaAccess;
import com.louiekury.media.upload.application.port.in.dto.PostAttachmentResultDto;
import com.louiekury.media.upload.application.service.query.GetPostAttachmentsService;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BoardPostMediaAccessAdapterIntegrationTest {
    private final UUID postId = UUID.randomUUID();
    private final UUID mediaId = UUID.randomUUID();
    private final ConcurrentLinkedQueue<String> requests = new ConcurrentLinkedQueue<>();
    private final AtomicInteger status = new AtomicInteger(200);
    private final CountDownLatch release = new CountDownLatch(1);
    private HttpServer server;
    private BoardPostMediaAccessAdapter adapter;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
                int code = status.get();
                if (code == 0) {
                    try {
                        release.await(6, TimeUnit.SECONDS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    code = 200;
                }
                exchange.sendResponseHeaders(code, -1);
            }
        });
        server.start();
        adapter = new BoardPostMediaAccessAdapter("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void stopServer() {
        release.countDown();
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("게시글 상세 GET의 성공과 삭제, 서버 장애를 공개와 거절, 확인 불가로 구분한다")
    void distinguishesPublicDeletedAndUnavailablePosts() {
        assertEquals(PostMediaAccess.PUBLIC, adapter.getPostMediaAccess(postId, mediaId, null));
        status.set(404);
        assertEquals(PostMediaAccess.DENIED, adapter.getPostMediaAccess(postId, mediaId, null));
        status.set(500);
        assertNull(adapter.getPostMediaAccess(postId, mediaId, null));
        String expected = "GET /api/posts/" + postId;
        assertEquals(List.of(expected, expected, expected), List.copyOf(requests));
    }

    @Test
    @DisplayName("게시판이 응답 제한 시간 안에 응답하지 않으면 공개 여부를 확인 불가로 처리한다")
    void treatsTimeoutAsUnavailable() {
        status.set(0);
        assertNull(adapter.getPostMediaAccess(postId, mediaId, null));
        assertEquals(List.of("GET /api/posts/" + postId), List.copyOf(requests));
    }

    @Test
    @DisplayName("같은 게시글에 사진 두 장이 있으면 게시판 상세 GET을 한 번만 호출한다")
    void requestsPostOnceForMultipleAttachments() {
        String id = postId.toString();
        var first = new PostAttachmentResultDto(id, mediaId.toString(), 1);
        var next = new PostAttachmentResultDto(id, UUID.randomUUID().toString(), 2);
        try (var service = new GetPostAttachmentsService(ids -> List.of(first, next), adapter)) {
            var items = service.getPostAttachments(List.of(id, id));
            assertEquals(2, items.size());
            assertEquals(List.of("GET /api/posts/" + postId), List.copyOf(requests));
        }
    }
}

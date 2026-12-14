package com.louiekury.media.upload.adapter.out.pet;

import com.louiekury.media.upload.application.port.out.GetPetMediaAccessPort.PetMediaAccess;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PetMediaAccessAdapterIntegrationTest {
    private static final String TEST_SECRET = "0123456789abcdef".repeat(2);
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private final UUID petId = UUID.randomUUID();
    private final UUID mediaId = UUID.randomUUID();
    private final UUID viewerId = UUID.randomUUID();
    private final AtomicInteger status = new AtomicInteger(204);
    private final ConcurrentLinkedQueue<Request> requests = new ConcurrentLinkedQueue<>();
    private HttpServer server;
    private PetMediaAccessAdapter adapter;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                requests
                    .add(
                        new Request(
                            exchange.getRequestMethod() + " " + exchange.getRequestURI(),
                            exchange.getRequestHeaders().getFirst("X-Account-Id"),
                            exchange.getRequestHeaders().getFirst("X-Internal-Token")
                        )
                    );
                exchange.sendResponseHeaders(status.get(), -1);
            }
        });
        server.start();
        adapter = new PetMediaAccessAdapter(
            "http://127.0.0.1:" + server.getAddress().getPort(),
            TEST_SECRET,
            Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    @DisplayName("Pet 확인에 조회 계정과 대상에 맞는 서명된 토큰을 보내고 204를 허용으로 매핑한다")
    void requestsAccessWithServiceToken() throws Exception {
        assertEquals(PetMediaAccess.ALLOWED, adapter.getPetMediaAccess(petId, mediaId, viewerId));
        Request request = requests.poll();
        assertNotNull(request);
        assertEquals("GET /api/internal/pets/" + petId + "/photos/" + mediaId + "/access", request.route());
        assertEquals(viewerId.toString(), request.viewer());
        var token = SignedJWT.parse(request.token());
        assertTrue(token.verify(new MACVerifier(TEST_SECRET.getBytes(StandardCharsets.UTF_8))));
        var claims = token.getJWTClaimsSet();
        assertEquals("media-service", claims.getIssuer());
        assertEquals("media-service", claims.getSubject());
        assertEquals(List.of("pet-service"), claims.getAudience());
        assertEquals("pet-profile-photos:read", claims.getStringClaim("scope"));
        assertEquals(NOW, claims.getIssueTime().toInstant());
        assertEquals(NOW.plusSeconds(60), claims.getExpirationTime().toInstant());
    }

    @Test
    @DisplayName("Pet의 404는 접근 거절로, 인증 거절과 서버 장애는 확인 불가로 구분한다")
    void mapsDenialAndUnavailableResponses() {
        status.set(404);
        assertEquals(PetMediaAccess.DENIED, adapter.getPetMediaAccess(petId, mediaId, viewerId));
        status.set(403);
        assertEquals(PetMediaAccess.UNAVAILABLE, adapter.getPetMediaAccess(petId, mediaId, viewerId));
        status.set(503);
        assertEquals(PetMediaAccess.UNAVAILABLE, adapter.getPetMediaAccess(petId, mediaId, viewerId));
    }

    private record Request(String route, String viewer, String token) {
    }
}

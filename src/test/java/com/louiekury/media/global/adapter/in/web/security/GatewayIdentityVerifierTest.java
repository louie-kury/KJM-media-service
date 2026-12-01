package com.louiekury.media.global.adapter.in.web.security;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GatewayIdentityVerifierTest {
    private static final Instant NOW = Instant.parse("2026-12-01T09:00:00Z");
    private static final String ACCOUNT_ID = "bba06f5a-c858-40c3-acd3-6db40831cd48";
    private static final String OTHER_ID = "49ba8182-ace4-4afe-ad69-c6dcf138938c";
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private final GatewayIdentityVerifier verifier = new GatewayIdentityVerifier(
        GatewayTestToken.ENCODED_SECRET,
        CLOCK
    );

    @Test
    @DisplayName("서명된 내부 토큰과 헤더의 계정이 같으면 업로더 UUID를 사용한다")
    void acceptsOnlyVerifiedGatewayIdentity() {
        assertEquals(
            UUID.fromString(ACCOUNT_ID),
            verifier.verify(ACCOUNT_ID, GatewayTestToken.valid(ACCOUNT_ID, NOW)).orElseThrow()
        );
    }

    @Test
    @DisplayName("다른 발급자, 대상, 계정, 서명 알고리즘과 위조 서명을 모두 거부한다")
    void rejectsMismatchedClaimsAndSignatures() {
        String trusted = GatewayTestToken.valid(ACCOUNT_ID, NOW);
        String payload = GatewayTestToken.claims(ACCOUNT_ID, ACCOUNT_ID, "gateway", "media-service", NOW, 60);
        assertAll(
            () -> assertTrue(verifier.verify(OTHER_ID, trusted).isEmpty(), "different account header"),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, token(payload.replace(ACCOUNT_ID, OTHER_ID))).isEmpty()),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, token(payload.replace("gateway", "auth"))).isEmpty()),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, token(payload.replace("media-service", "board"))).isEmpty()),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, GatewayTestToken.forged(payload)).isEmpty()),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, GatewayTestToken.sign(payload, "HS384")).isEmpty())
        );
    }

    @Test
    @DisplayName("만료되거나 수명이 긴 내부 토큰과 계정 정보가 불완전한 요청은 거부한다")
    void rejectsExpiredOrIncompleteIdentity() {
        String trusted = GatewayTestToken.valid(ACCOUNT_ID, NOW);
        String payload = claimsWithLifetime(ACCOUNT_ID, 60);
        assertAll(
            () -> assertTrue(
                verifier.verify(ACCOUNT_ID, GatewayTestToken.valid(ACCOUNT_ID, NOW.minusSeconds(90))).isEmpty()
            ),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, token(claimsWithLifetime(ACCOUNT_ID, 120))).isEmpty()),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, token(payload.replaceAll("\"iat\":\\d+,", ""))).isEmpty()),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, token(payload.replaceAll("\"exp\":\\d+,", ""))).isEmpty()),
            () -> assertTrue(verifier.verify(null, trusted).isEmpty()),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, null).isEmpty()),
            () -> assertTrue(verifier.verify("not-a-uuid", token(claimsWithLifetime("not-a-uuid", 60))).isEmpty()),
            () -> assertTrue(new GatewayIdentityVerifier("", CLOCK).verify(ACCOUNT_ID, trusted).isEmpty())
        );
    }

    private static String claimsWithLifetime(String accountId, int ttlSeconds) {
        return GatewayTestToken.claims(accountId, accountId, "gateway", "media-service", NOW, ttlSeconds);
    }

    private static String token(String payload) {
        return GatewayTestToken.sign(payload, "HS256");
    }
}

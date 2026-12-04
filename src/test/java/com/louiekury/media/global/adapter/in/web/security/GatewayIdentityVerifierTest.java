package com.louiekury.media.global.adapter.in.web.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GatewayIdentityVerifierTest {
    private static final Instant NOW = Instant.parse("2026-12-01T09:00:00Z");
    private static final String ACCOUNT_ID = "bba06f5a-c858-40c3-acd3-6db40831cd48";
    private static final String OTHER_ID = "49ba8182-ace4-4afe-ad69-c6dcf138938c";
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private final GatewayIdentityVerifier verifier = new GatewayIdentityVerifier(GatewayTestToken.TEST_SECRET, CLOCK);

    @Test
    @DisplayName("서명된 내부 토큰과 헤더의 계정이 같으면 업로더 UUID를 사용한다")
    void acceptsOnlyVerifiedGatewayIdentity() {
        assertEquals(
            UUID.fromString(ACCOUNT_ID),
            verifier.verify(ACCOUNT_ID, GatewayTestToken.valid(ACCOUNT_ID, NOW)).orElseThrow()
        );
    }

    @ParameterizedTest
    @CsvFileSource(resources = "/fixtures/gateway-internal-tokens.csv")
    @DisplayName("Gateway의 실제 발급기로 만든 합성 내부 토큰을 수용한다")
    void acceptsTokensIssuedByGateway(int keyLength, String token) {
        GatewayIdentityVerifier candidate = new GatewayIdentityVerifier("g".repeat(keyLength), CLOCK);
        assertEquals(UUID.fromString(ACCOUNT_ID), candidate.verify(ACCOUNT_ID, token).orElseThrow());
    }

    @ParameterizedTest
    @CsvSource({"32, HS256", "47, HS256", "48, HS384", "63, HS384", "64, HS512", "65, HS512"})
    @DisplayName("원문 UTF-8 키 바이트 길이에 맞는 HMAC 알고리즘만 수용한다")
    void requiresTheHmacAlgorithmForTheKeyLength(int keyLength, String algorithm) {
        String secret = "k".repeat(keyLength);
        byte[] key = secret.getBytes(StandardCharsets.UTF_8);
        GatewayIdentityVerifier candidate = new GatewayIdentityVerifier(secret, CLOCK);
        String payload = claimsWithLifetime(ACCOUNT_ID, 60);
        assertEquals(
            UUID.fromString(ACCOUNT_ID),
            candidate.verify(ACCOUNT_ID, GatewayTestToken.sign(payload, algorithm, key)).orElseThrow()
        );
        for (String otherAlgorithm : new String[]{"HS256", "HS384", "HS512"}) {
            if (!algorithm.equals(otherAlgorithm)) {
                assertTrue(candidate.verify(ACCOUNT_ID, GatewayTestToken.sign(payload, otherAlgorithm, key)).isEmpty());
            }
        }
    }

    @Test
    @DisplayName("앞뒤 공백을 포함한 UTF-8 바이트를 그대로 사용하고 31바이트 키는 거부한다")
    void preservesWhitespaceAndCountsUtf8Bytes() {
        String secret = " " + "가".repeat(10) + " ";
        String payload = claimsWithLifetime(ACCOUNT_ID, 60);
        String signedToken = GatewayTestToken.sign(payload, "HS256", secret.getBytes(StandardCharsets.UTF_8));
        assertAll(
            () -> assertEquals(
                UUID.fromString(ACCOUNT_ID),
                new GatewayIdentityVerifier(secret, CLOCK).verify(ACCOUNT_ID, signedToken).orElseThrow()
            ),
            () -> assertThrows(
                IllegalArgumentException.class,
                () -> new GatewayIdentityVerifier(" " + "가".repeat(10), CLOCK)
            )
        );
    }

    @Test
    @DisplayName("Base64 형태인 값은 원문 UTF-8 키로만 검증한다")
    void doesNotDecodeBase64LookingKey() {
        byte[] otherKey = "x".repeat(32).getBytes(StandardCharsets.UTF_8);
        String secret = Base64.getEncoder().encodeToString(otherKey);
        String payload = claimsWithLifetime(ACCOUNT_ID, 60);
        GatewayIdentityVerifier candidate = new GatewayIdentityVerifier(secret, CLOCK);
        String literalToken = GatewayTestToken.sign(payload, "HS256", secret.getBytes(StandardCharsets.UTF_8));
        String decodedToken = GatewayTestToken.sign(payload, "HS256", otherKey);
        assertEquals(UUID.fromString(ACCOUNT_ID), candidate.verify(ACCOUNT_ID, literalToken).orElseThrow());
        assertTrue(candidate.verify(ACCOUNT_ID, decodedToken).isEmpty());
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
    @DisplayName("서명 없는 JWT, RSA 서명 JWT, 손상된 토큰을 거부한다")
    void rejectsNonHmacAndMalformedTokens() throws Exception {
        JWTClaimsSet claims = JWTClaimsSet.parse(claimsWithLifetime(ACCOUNT_ID, 60));
        KeyPairGenerator rsa = KeyPairGenerator.getInstance("RSA");
        rsa.initialize(2048);
        SignedJWT signedRsaToken = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        signedRsaToken.sign(new RSASSASigner(rsa.generateKeyPair().getPrivate()));
        String trusted = GatewayTestToken.valid(ACCOUNT_ID, NOW);
        String malformedToken = trusted.substring(0, trusted.lastIndexOf('.')) + ".!";
        assertAll(
            () -> assertTrue(verifier.verify(ACCOUNT_ID, new PlainJWT(claims).serialize()).isEmpty()),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, signedRsaToken.serialize()).isEmpty()),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, malformedToken).isEmpty())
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
            () -> assertTrue(verifier.verify(ACCOUNT_ID, token(claimsWithLifetime(ACCOUNT_ID, 301))).isEmpty()),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, token(payload.replaceAll("\"iat\":\\d+,", ""))).isEmpty()),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, token(payload.replaceAll("\"exp\":\\d+,", ""))).isEmpty()),
            () -> assertTrue(verifier.verify(null, trusted).isEmpty()),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, null).isEmpty()),
            () -> assertTrue(verifier.verify("not-a-uuid", token(claimsWithLifetime("not-a-uuid", 60))).isEmpty()),
            () -> assertTrue(new GatewayIdentityVerifier("", CLOCK).verify(ACCOUNT_ID, trusted).isEmpty())
        );
    }

    @ParameterizedTest
    @ValueSource(ints = {60, 300})
    @DisplayName("기본 60초와 허용 상한 300초의 토큰을 수용한다")
    void acceptsTheDefaultAndMaximumLifetime(int ttlSeconds) {
        String signedToken = token(claimsWithLifetime(ACCOUNT_ID, ttlSeconds));
        assertEquals(UUID.fromString(ACCOUNT_ID), verifier.verify(ACCOUNT_ID, signedToken).orElseThrow());
    }

    @Test
    @DisplayName("미래 발급 5초를 허용하고 6초나 이미 만료된 토큰은 거부한다")
    void enforcesExpirationAndIssuedAtBoundaries() {
        assertAll(
            () -> assertEquals(
                UUID.fromString(ACCOUNT_ID),
                verifier.verify(ACCOUNT_ID, token(claimsAt(NOW.plusSeconds(5), 60))).orElseThrow()
            ),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, token(claimsAt(NOW.plusSeconds(6), 60))).isEmpty()),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, token(claimsAt(NOW.minusSeconds(60), 60))).isEmpty()),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, token(claimsAt(NOW.plusSeconds(5), 0))).isEmpty()),
            () -> assertTrue(verifier.verify(ACCOUNT_ID, token(claimsAt(NOW.plusSeconds(5), -1))).isEmpty())
        );
    }

    @Test
    @DisplayName("클레임 누락이나 잘못된 원본 JSON 타입을 거부한다")
    void rejectsInvalidClaimShapes() {
        String payload = claimsWithLifetime(ACCOUNT_ID, 60);
        String issuedAt = Long.toString(NOW.getEpochSecond());
        assertAll(
            () -> assertRejected(payload.replace("[\"media-service\"]", "\"media-service\"")),
            () -> assertRejected(payload.replace("[\"media-service\"]", "[\"media-service\",\"other-service\"]")),
            () -> assertRejected(payload.replace("[\"media-service\"]", "[\"media-service\",\"media-service\"]")),
            () -> assertRejected(payload.replaceAll("\"iss\":\"[^\"]+\",", "")),
            () -> assertRejected(payload.replaceAll("\"sub\":\"[^\"]+\",", "")),
            () -> assertRejected(payload.replaceAll("\"accountId\":\"[^\"]+\",", "")),
            () -> assertRejected(payload.replaceAll(",\"jti\":\"[^\"]+\"", "")),
            () -> assertRejected(payload.replaceAll("\"jti\":\"[^\"]+\"", "\"jti\":42")),
            () -> assertRejected(payload.replaceAll("\"jti\":\"[^\"]+\"", "\"jti\":\"fixture\"")),
            () -> assertRejected(payload.replace("\"iat\":" + issuedAt, "\"iat\":\"" + issuedAt + "\"")),
            () -> assertRejected(payload.replace("\"exp\":" + NOW.plusSeconds(60).getEpochSecond(), "\"exp\":true"))
        );
    }

    private void assertRejected(String payload) {
        assertTrue(verifier.verify(ACCOUNT_ID, token(payload)).isEmpty());
    }

    private static String claimsAt(Instant issuedAt, int ttlSeconds) {
        return GatewayTestToken.claims(ACCOUNT_ID, ACCOUNT_ID, "gateway", "media-service", issuedAt, ttlSeconds);
    }

    private static String claimsWithLifetime(String accountId, int ttlSeconds) {
        return GatewayTestToken.claims(accountId, accountId, "gateway", "media-service", NOW, ttlSeconds);
    }

    private static String token(String payload) {
        return GatewayTestToken.sign(payload, "HS256");
    }
}

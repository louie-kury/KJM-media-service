package com.louiekury.media.global.adapter.in.web.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class GatewayTestToken {
    private static final byte[] TEST_KEY = "0123456789abcdef".repeat(2).getBytes(StandardCharsets.UTF_8);
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();
    static final String ENCODED_SECRET = Base64.getEncoder().encodeToString(TEST_KEY);

    private GatewayTestToken() {
    }

    static String valid(String uuid, Instant now) {
        return sign(claims(uuid, uuid, "gateway", "media-service", now, 60), "HS256");
    }

    static String claims(String sub, String accountId, String issuer, String audience, Instant iat, int ttlSeconds) {
        return """
            {"sub":"%s","accountId":"%s","iss":"%s","aud":["%s"],"iat":%d,"exp":%d,"jti":"fixture"}
            """
            .formatted(
                sub,
                accountId,
                issuer,
                audience,
                iat.getEpochSecond(),
                iat.plusSeconds(ttlSeconds).getEpochSecond()
            );
    }

    static String sign(String payload, String algorithm) {
        return sign(payload, algorithm, TEST_KEY);
    }

    static String forged(String payload) {
        return sign(payload, "HS256", "f".repeat(32).getBytes(StandardCharsets.UTF_8));
    }

    private static String sign(String payload, String algorithm, byte[] key) {
        String input = encode("{\"alg\":\"" + algorithm + "\"}") + "." + encode(payload);
        try {
            String macName = "HmacSHA" + algorithm.substring(2);
            Mac mac = Mac.getInstance(macName);
            mac.init(new SecretKeySpec(key, macName));
            return input + "." + BASE64_URL.encodeToString(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static String encode(String value) {
        return BASE64_URL.encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}

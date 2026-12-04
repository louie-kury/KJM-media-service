package com.louiekury.media.global.adapter.in.web.security;

import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

public class GatewayIdentityVerifier {
    private static final Duration MAX_TOKEN_LIFETIME = Duration.ofSeconds(300);
    private static final Duration ISSUED_AT_SKEW = Duration.ofSeconds(5);

    private final Clock clock;
    private final NimbusJwtDecoder decoder;

    public GatewayIdentityVerifier(String secret, Clock clock) {
        this.clock = clock;
        this.decoder = secret == null || secret.isEmpty() ? null : newDecoder(secret, clock);
    }

    public Optional<UUID> verify(String accountId, String token) {
        if (decoder == null || accountId == null || token == null || token.isBlank()) {
            return Optional.empty();
        }

        try {
            UUID accountUuid = UUID.fromString(accountId);
            if (!accountUuid.toString().equalsIgnoreCase(accountId)) {
                return Optional.empty();
            }

            Jwt jwt = decoder.decode(token);
            // Nimbus can normalize an audience string and truncate or overflow NumericDate values.
            var claims = SignedJWT.parse(jwt.getTokenValue()).getPayload().toJSONObject();
            if (claims == null || !"gateway".equals(claims.get(JwtClaimNames.ISS))
                || !List.of("media-service").equals(claims.get(JwtClaimNames.AUD))
                || !accountId.equals(claims.get(JwtClaimNames.SUB)) || !accountId.equals(claims.get("accountId"))
                || !(claims.get(JwtClaimNames.JTI) instanceof String tokenId)
                || !UUID.fromString(tokenId).toString().equalsIgnoreCase(tokenId)
                || !matchesEpochSecond(claims.get(JwtClaimNames.IAT), jwt.getIssuedAt())
                || !matchesEpochSecond(claims.get(JwtClaimNames.EXP), jwt.getExpiresAt()) || !isWithinLifetime(jwt)) {
                return Optional.empty();
            }
            return Optional.of(accountUuid);
        } catch (JwtException | IllegalArgumentException | ParseException invalidToken) {
            return Optional.empty();
        }
    }

    private static boolean matchesEpochSecond(Object raw, Instant timestamp) {
        return raw instanceof Long epochSecond && timestamp != null && epochSecond == timestamp.getEpochSecond();
    }

    private boolean isWithinLifetime(Jwt jwt) {
        Instant issuedAt = jwt.getIssuedAt();
        Instant expiresAt = jwt.getExpiresAt();
        Instant now = clock.instant();
        return issuedAt != null && expiresAt != null && !issuedAt.isAfter(now.plus(ISSUED_AT_SKEW))
            && expiresAt.isAfter(now) && expiresAt.isAfter(issuedAt)
            && Duration.between(issuedAt, expiresAt).compareTo(MAX_TOKEN_LIFETIME) <= 0;
    }

    private static NimbusJwtDecoder newDecoder(String secret, Clock clock) {
        byte[] key = secret.getBytes(StandardCharsets.UTF_8);
        if (key.length < 32) {
            throw new IllegalArgumentException("MEDIA_INTERNAL_TOKEN_SECRET must be at least 32 UTF-8 bytes");
        }

        MacAlgorithm algorithm = MacAlgorithm.HS256;
        if (key.length >= 64) {
            algorithm = MacAlgorithm.HS512;
        } else if (key.length >= 48) {
            algorithm = MacAlgorithm.HS384;
        }
        String keyAlgorithm = switch (algorithm) {
            case HS256 -> "HmacSHA256";
            case HS384 -> "HmacSHA384";
            case HS512 -> "HmacSHA512";
        };
        NimbusJwtDecoder decoder = NimbusJwtDecoder
            .withSecretKey(new SecretKeySpec(key, keyAlgorithm))
            .macAlgorithm(algorithm)
            .build();
        var timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        decoder.setJwtValidator(timestamps);
        return decoder;
    }
}

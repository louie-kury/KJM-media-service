package com.louiekury.media.global.adapter.in.web.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

public class GatewayIdentityVerifier {
    private static final Duration MAX_TOKEN_LIFETIME = Duration.ofSeconds(60);
    private static final Duration ISSUED_AT_SKEW = Duration.ofSeconds(5);

    private final Clock clock;
    private final NimbusJwtDecoder decoder;

    public GatewayIdentityVerifier(String encodedSecret, Clock clock) {
        this.clock = clock;
        this.decoder = encodedSecret == null || encodedSecret.isBlank() ? null : newDecoder(encodedSecret, clock);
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
            if (!"gateway".equals(jwt.getClaimAsString(JwtClaimNames.ISS))
                || !List.of("media-service").equals(jwt.getAudience()) || !accountId.equals(jwt.getSubject())
                || !accountId.equals(jwt.getClaims().get("accountId")) || !isWithinLifetime(jwt)) {
                return Optional.empty();
            }
            return Optional.of(accountUuid);
        } catch (JwtException | IllegalArgumentException invalidToken) {
            return Optional.empty();
        }
    }

    private boolean isWithinLifetime(Jwt jwt) {
        Instant issuedAt = jwt.getIssuedAt();
        Instant expiresAt = jwt.getExpiresAt();
        Instant now = clock.instant();
        return issuedAt != null && expiresAt != null && !issuedAt.isAfter(now.plus(ISSUED_AT_SKEW))
            && expiresAt.isAfter(now) && expiresAt.isAfter(issuedAt)
            && Duration.between(issuedAt, expiresAt).compareTo(MAX_TOKEN_LIFETIME) <= 0;
    }

    private static NimbusJwtDecoder newDecoder(String encodedSecret, Clock clock) {
        byte[] secret;
        try {
            secret = Base64.getDecoder().decode(encodedSecret);
        } catch (IllegalArgumentException invalidBase64) {
            throw new IllegalArgumentException("MEDIA_INTERNAL_TOKEN_SECRET must encode 32 bytes in Base64");
        }
        if (secret.length != 32) {
            throw new IllegalArgumentException("MEDIA_INTERNAL_TOKEN_SECRET must encode 32 bytes in Base64");
        }

        NimbusJwtDecoder decoder = NimbusJwtDecoder
            .withSecretKey(new SecretKeySpec(secret, "HmacSHA256"))
            .macAlgorithm(MacAlgorithm.HS256)
            .build();
        var defaultClaims = MappedJwtClaimSetConverter.withDefaults(Map.of());
        decoder.setClaimSetConverter(claims -> {
            // The default converter can derive an issue time from the expiration.
            if (claims.get(JwtClaimNames.IAT) == null || claims.get(JwtClaimNames.EXP) == null) {
                throw new BadJwtException("Internal token timestamps are required");
            }
            return defaultClaims.convert(claims);
        });
        var timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        decoder.setJwtValidator(timestamps);
        return decoder;
    }
}

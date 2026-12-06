package com.louiekury.media.global.adapter.in.web.security;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.JwtClaimNames;

public class GatewayIdentityVerifier {
    private static final Duration MAX_TOKEN_LIFETIME = Duration.ofSeconds(300);

    private final GatewayInternalTokenVerifier tokens;

    public GatewayIdentityVerifier(String secret, Clock clock) {
        this.tokens = new GatewayInternalTokenVerifier(secret, clock);
    }

    public Optional<UUID> verify(String accountId, String token) {
        if (accountId == null) {
            return Optional.empty();
        }

        try {
            UUID accountUuid = UUID.fromString(accountId);
            if (!accountUuid.toString().equalsIgnoreCase(accountId)) {
                return Optional.empty();
            }

            return tokens
                .verify(token, MAX_TOKEN_LIFETIME)
                .filter(
                    claims -> accountId.equals(claims.get(JwtClaimNames.SUB))
                        && accountId.equals(claims.get("accountId"))
                )
                .map(claims -> accountUuid);
        } catch (IllegalArgumentException invalidAccount) {
            return Optional.empty();
        }
    }
}

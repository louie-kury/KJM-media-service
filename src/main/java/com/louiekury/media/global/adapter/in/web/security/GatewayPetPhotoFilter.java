package com.louiekury.media.global.adapter.in.web.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.springframework.http.HttpMethod;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.web.filter.OncePerRequestFilter;

public class GatewayPetPhotoFilter extends OncePerRequestFilter {
    public static final String PATH = "/api/internal/pets";
    public static final String OWNER_ATTRIBUTE = "media.authenticatedPetPhotoOwner";
    private final GatewayInternalTokenVerifier tokens;

    public GatewayPetPhotoFilter(String secret, Clock clock) {
        tokens = new GatewayInternalTokenVerifier(secret, clock, "pet-service");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        if (!HttpMethod.PUT.matches(request.getMethod()) && !HttpMethod.GET.matches(request.getMethod())) {
            response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
            return;
        }
        if (!tokens.isConfigured()) {
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            return;
        }
        String token = GatewayIdentityFilter.singleHeader(request, "X-Internal-Token");
        var claims = tokens.verify(token, Duration.ofSeconds(60)).orElse(null);
        if (claims == null) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        if (!"pet-service".equals(claims.get(JwtClaimNames.SUB))
            || !"pet-profile-photos:manage".equals(claims.get("scope"))) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }

        String ownerHeader = GatewayIdentityFilter.singleHeader(request, "X-Account-Id");
        UUID ownerId = parseOwner(ownerHeader);
        if (ownerId == null) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }
        request.setAttribute(OWNER_ATTRIBUTE, ownerId);
        chain.doFilter(request, response);
    }

    private static UUID parseOwner(String header) {
        if (header == null) {
            return null;
        }
        try {
            UUID parsed = UUID.fromString(header);
            return parsed.toString().equalsIgnoreCase(header) ? parsed : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}

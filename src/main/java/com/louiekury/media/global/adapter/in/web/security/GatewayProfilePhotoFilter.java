package com.louiekury.media.global.adapter.in.web.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import org.springframework.http.HttpMethod;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.web.filter.OncePerRequestFilter;

public class GatewayProfilePhotoFilter extends OncePerRequestFilter {
    public static final String PATH = "/api/internal/member-profiles";
    public static final String AUTHENTICATED_ATTRIBUTE = "media.authenticatedProfilePhotoService";
    private final GatewayInternalTokenVerifier tokens;

    public GatewayProfilePhotoFilter(String secret, Clock clock) {
        tokens = new GatewayInternalTokenVerifier(secret, clock, "member-service");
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
        var token = GatewayIdentityFilter.singleHeader(request, "X-Internal-Token");
        var claims = tokens.verify(token, Duration.ofSeconds(60)).orElse(null);
        if (claims == null) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        if (!"member-service".equals(claims.get(JwtClaimNames.SUB))
            || !"profile-photos:manage".equals(claims.get("scope")) || claims.containsKey("accountId")) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        request.setAttribute(AUTHENTICATED_ATTRIBUTE, Boolean.TRUE);
        chain.doFilter(request, response);
    }
}

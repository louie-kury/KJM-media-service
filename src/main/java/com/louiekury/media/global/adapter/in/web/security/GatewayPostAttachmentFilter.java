package com.louiekury.media.global.adapter.in.web.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.web.filter.OncePerRequestFilter;

public class GatewayPostAttachmentFilter extends OncePerRequestFilter {
    public static final String POSTS_PATH = "/api/internal/posts";
    public static final String AUTHENTICATED_ATTRIBUTE = "media.authenticatedPostAttachmentService";
    private static final Duration MAX_TOKEN_LIFETIME = Duration.ofSeconds(60);

    private final GatewayInternalTokenVerifier tokens;

    public GatewayPostAttachmentFilter(String secret, Clock clock) {
        this.tokens = new GatewayInternalTokenVerifier(secret, clock);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !HttpMethod.POST.matches(request.getMethod()) && !HttpMethod.PUT.matches(request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        if (!tokens.isConfigured()) {
            reject(response, HttpStatus.SERVICE_UNAVAILABLE, "게시판 서비스 인증이 준비되지 않았습니다.");
            return;
        }
        var token = GatewayIdentityFilter.singleHeader(request, "X-Internal-Token");
        var claims = tokens.verify(token, MAX_TOKEN_LIFETIME).orElse(null);
        if (claims == null) {
            reject(response, HttpStatus.UNAUTHORIZED, "게시판 서비스 인증이 필요합니다.");
            return;
        }
        if (!"board-service".equals(claims.get(JwtClaimNames.SUB))
            || !"post-attachments:link".equals(claims.get("scope")) || claims.containsKey("accountId")) {
            reject(response, HttpStatus.FORBIDDEN, "게시글 첨부 연결 권한이 없습니다.");
            return;
        }

        request.setAttribute(AUTHENTICATED_ATTRIBUTE, Boolean.TRUE);
        chain.doFilter(request, response);
    }

    private static void reject(HttpServletResponse response, HttpStatus status, String message) throws IOException {
        response.setStatus(status.value());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"code\":\"" + status.name() + "\",\"message\":\"" + message + "\"}");
    }
}

package com.louiekury.media.global.adapter.in.web.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

@RequiredArgsConstructor
public class GatewayIdentityFilter extends OncePerRequestFilter {
    public static final String ACCOUNT_ATTRIBUTE = "media.authenticatedAccountId";
    public static final String UPLOAD_PATH = "/api/media";

    private final GatewayIdentityVerifier verifier;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !(HttpMethod.POST.matches(request.getMethod()) || HttpMethod.DELETE.matches(request.getMethod())
            || HttpMethod.GET.matches(request.getMethod()) || HttpMethod.HEAD.matches(request.getMethod()));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        boolean read = HttpMethod.GET.matches(request.getMethod()) || HttpMethod.HEAD.matches(request.getMethod());
        if (read && request.getHeader("X-Account-Id") == null && request.getHeader("X-Internal-Token") == null
            && request.getHeader("Authorization") == null) {
            chain.doFilter(request, response);
            return;
        }
        Optional<UUID> accountId = verifier
            .verify(singleHeader(request, "X-Account-Id"), singleHeader(request, "X-Internal-Token"));
        if (accountId.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("{\"code\":\"UNAUTHORIZED\",\"message\":\"인증이 필요합니다.\"}");
            return;
        }

        request.setAttribute(ACCOUNT_ATTRIBUTE, accountId.get());
        chain.doFilter(request, response);
    }

    private static String singleHeader(HttpServletRequest request, String name) {
        Enumeration<String> values = request.getHeaders(name);
        if (values == null || !values.hasMoreElements()) {
            return null;
        }
        String value = values.nextElement();
        return values.hasMoreElements() ? null : value;
    }
}

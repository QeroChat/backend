/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.config;

import cz.rob24dev.chatapp.server.services.tokens.AuthorizationService;
import cz.rob24dev.chatapp.server.services.RateLimitingService;
import io.github.bucket4j.Bucket;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.NonNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

public class WebFilter extends OncePerRequestFilter {

    private final AuthorizationService authorizationService;
    private final RateLimitingService rateLimitingService;
    private final AntPathMatcher antPathMatcher = new AntPathMatcher();

    private static final List<String> PUBLIC_PATHS = List.of(
            "/v1/auth/register",
            "/v1/auth/login",
            "/v1/auth/forgot-password",
            "/v1/auth/reset-password",
            "/v1/users/me/confirm-email",
            "/v1/beta/signup",
            "/v1/auth/accept-invite",
            "/v1/auth/refresh",
            "/v1/auth/logout",
            "/qero-websocket"
    );

    public WebFilter(AuthorizationService authorizationService, RateLimitingService rateLimitingService) {
        this.authorizationService = authorizationService;
        this.rateLimitingService = rateLimitingService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull FilterChain filterChain) throws ServletException, IOException {
        String clientIp = request.getRemoteAddr();
        Bucket bucket = rateLimitingService.resolveBucket(clientIp);
        String path = request.getServletPath();
        boolean isPublic = PUBLIC_PATHS.stream().anyMatch(publicPath -> antPathMatcher.match(publicPath, path));
        long cost = !isPublic ? 1 : path.startsWith("/qero-websocket") ? 5 : 30;

        if(!bucket.tryConsume(cost)) {
            writeJson(response, HttpStatus.TOO_MANY_REQUESTS, "Zpomal!");
            return;
        }

        if(request.getMethod().equalsIgnoreCase("OPTIONS") || isPublic) {
            filterChain.doFilter(request, response);
            return;
        }

        String fullToken = request.getHeader("Authorization");
        if(fullToken == null || !fullToken.startsWith("Bearer ")) {
            writeJson(response, HttpStatus.UNAUTHORIZED, "Chybí autorizační token, nebo je neplatný.");
            return;
        }
        fullToken = fullToken.substring(7);
        AuthorizationService.AuthToken authToken = authorizationService.authenticate(fullToken);
        UUID userId = authToken == null ? null : authToken.userId();
        if(userId != null) {
            request.setAttribute("authenticatedUserId", userId);
            request.setAttribute("authenticatedSessionId", authToken.sessionId());

            UsernamePasswordAuthenticationToken usernamePasswordAuthenticationToken
                    = UsernamePasswordAuthenticationToken.authenticated(userId, null, List.of(new SimpleGrantedAuthority("ROLE_USER")));

            usernamePasswordAuthenticationToken.setDetails(new WebAuthenticationDetails(request));
            SecurityContextHolder.getContext().setAuthentication(usernamePasswordAuthenticationToken);
            filterChain.doFilter(request, response);
        } else writeJson(response, HttpStatus.UNAUTHORIZED, "Chybí autorizační token, nebo je neplatný.");
    }

    private void writeJson(HttpServletResponse response, HttpStatus status, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"message\":\"" + message + "\"}");
        response.getWriter().flush();
    }
}

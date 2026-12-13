/*
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.services.tokens;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTVerifier;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTCreationException;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import cz.rob24dev.chatapp.server.models.Session;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.services.UserService;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
@Slf4j
public class AuthorizationService {

    private static final String VERSION_CLAIM = "ver";

    public record AuthToken(UUID userId, UUID sessionId) {}

    private final UserService userService;
    private final RevokedSessions revokedSessions;
    @Value("${jwt.secret.key}")
    private String secretKey;
    @Value("${jwt.ttl.days:1}")
    private int tokenTtlDays;
    @Value("${jwt.ttl.remember.days:30}")
    private int maxDaysRemember;
    private Algorithm algorithm;
    private JWTVerifier verifier;
    private JWTVerifier refreshVerifier;


    public AuthorizationService(UserService userService, RevokedSessions revokedSessions) {
        this.userService = userService;
        this.revokedSessions = revokedSessions;
    }

    @PostConstruct
    void init() {
        if (secretKey.getBytes(java.nio.charset.StandardCharsets.UTF_8).length < 32)
            log.warn("JWT_SECRET is shorter than 32 bytes – generate a longer one (e.g. openssl rand -base64 48)");
        algorithm = Algorithm.HMAC256(secretKey);
        verifier = JWT.require(algorithm).withIssuer("chatapp").build();
        refreshVerifier = JWT.require(algorithm).withIssuer("chatapp")
                .acceptExpiresAt(Duration.ofDays(maxDaysRemember).toSeconds())
                .build();
    }

    public String generateToken(Session session) {
        User user = session.getUser();
        try {
            return JWT.create()
                    .withIssuer("chatapp")
                    .withClaim("ID", user.getId().toString())
                    .withClaim(VERSION_CLAIM, user.getTokenVersion())
                    .withClaim("sid", session.getId().toString())
                    .withJWTId(session.getCurrentTokenId().toString())
                    .withClaim("auth_time", session.getCreatedAt().toString())
                    .withExpiresAt(Instant.now().plus(tokenTtlDays, ChronoUnit.DAYS))
                    .sign(algorithm);
        } catch (JWTCreationException ex) {
            log.error("An error occurred while creating the token: {}", ex.getMessage());
            return null;
        }
    }

    public AuthToken authenticate(String token) {
        try {
            DecodedJWT jwt = verifier.verify(token);
            String idClaim = jwt.getClaim("ID").asString();
            if (idClaim == null) return null;
            UUID id = UUID.fromString(idClaim);

            User user = userService.findActiveUser(id).orElse(null);
            if (user == null) return null;

            Integer version = jwt.getClaim(VERSION_CLAIM).asInt();
            if ((version == null ? 0 : version) != user.getTokenVersion()) return null;

            String sid = jwt.getClaim("sid").asString();
            if (sid == null) return null;
            UUID sessionId = UUID.fromString(sid);
            if (revokedSessions.isRevoked(sessionId)) return null;

            return new AuthToken(id, sessionId);
        } catch (JWTVerificationException | IllegalArgumentException | NullPointerException ex) {
            return null;
        }
    }

    public UUID verifyToken(String token) {
        AuthToken auth = authenticate(token);
        return auth == null ? null : auth.userId();
    }

    public DecodedJWT verifyIgnoringExpiry(String token) {
        try {
            return refreshVerifier.verify(token);
        } catch (JWTVerificationException ex) {
            return null;
        }
    }
}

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

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
@Slf4j
public class AuthorizationService {

    private static final String VERSION_CLAIM = "ver";
    public record AuthToken(UUID userId, UUID sessionId) {}

    private final UserService userService;
    private final SessionsService sessionsService;
    @Value("${jwt.secret.key}")
    private String secretKey;
    private Algorithm algorithm;
    private JWTVerifier verifier;

    public AuthorizationService(UserService userService, SessionsService sessionsService) {
        this.userService = userService;
        this.sessionsService = sessionsService;
    }

    @PostConstruct
    void init() {
        if (secretKey.getBytes(java.nio.charset.StandardCharsets.UTF_8).length < 32)
            log.warn("JWT_SECRET is shorter than 32 bytes – generate a longer one (e.g. openssl rand -base64 48)");
        algorithm = Algorithm.HMAC256(secretKey);
        verifier = JWT.require(algorithm).withIssuer("chatapp").build();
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
                    .withExpiresAt(Instant.now().plus(1, ChronoUnit.DAYS))
                    .sign(algorithm);
        } catch (JWTCreationException ex) {
            log.error("An error occurred while creating the token: {}", ex.getMessage());
            return null;
        }
    }

    public AuthToken verifyToken(String token) {
        try {
            DecodedJWT jwt = verifier.verify(token);
            String idClaim = jwt.getClaim("ID").asString();
            if (idClaim == null) return null;
            UUID id = UUID.fromString(idClaim);

            User user = userService.findActiveUser(id).orElse(null);
            if (user == null) return null;

            Integer version = jwt.getClaim(VERSION_CLAIM).asInt();
            if ((version == null ? 0 : version) != user.getTokenVersion()) return null;

            String sessionId = jwt.getClaim("sid").asString();
            if(sessionId == null || sessionsService.isRevoked(UUID.fromString(sessionId))) return null;

            return new AuthToken(id, UUID.fromString(sessionId));
        } catch (JWTVerificationException | IllegalArgumentException ex) {
            return null;
        }
    }

}

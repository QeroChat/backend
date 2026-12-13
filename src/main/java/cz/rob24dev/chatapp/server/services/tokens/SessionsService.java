/*
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.services.tokens;

import cz.rob24dev.chatapp.server.models.Session;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.logs.LogType;
import cz.rob24dev.chatapp.server.repositories.SessionsRepository;
import cz.rob24dev.chatapp.server.services.AuditLogsService;
import cz.rob24dev.chatapp.server.services.UserService;
import cz.rob24dev.chatapp.server.utils.Utils;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class SessionsService {

    private final SessionsRepository sessionsRepository;
    private final Map<UUID, LocalDateTime> revoked = new ConcurrentHashMap<>();
    private final AuditLogsService auditLogsService;
    private final UserService userService;
    @Value("${jwt.ttl.days}")
    private int maxDays;
    @Value("${jwt.ttl.remember.days}")
    private int maxDaysRemember;


    public SessionsService(SessionsRepository sessionsRepository, AuditLogsService auditLogsService, UserService userService) {
        this.sessionsRepository = sessionsRepository;
        this.auditLogsService = auditLogsService;
        this.userService = userService;
    }

    public Session getSessionById(UUID sessionId) {
        return sessionsRepository.findById(sessionId).orElse(null);
    }


    @Transactional
    public Session createNew(User user, boolean remember, String userAgent) {
        Session session = new Session();
        session.setUser(user);
        session.setRemember(remember);
        session.setUserAgent(userAgent);
        session.setLastUsedAt(LocalDateTime.now());
        session.setCurrentTokenId(UUID.randomUUID());
        sessionsRepository.saveAndFlush(session);
        return session;
    }

    @Transactional
    public RefreshResult refresh(UUID sessionId, UUID tokenId, UUID userId, int tokenVersion, String userAgent) {
        Session session = getSessionById(sessionId);
        if (session == null || session.getRevokedAt() != null || !session.getUser().getId().equals(userId)) return RefreshResult.rejected();

        LocalDateTime now = LocalDateTime.now();
        if (!isActive(session, now)) {
            revoke(session, now);
            return RefreshResult.rejected();
        }

        if (!tokenId.equals(session.getCurrentTokenId())) {
            boolean concurrent = tokenId.equals(session.getPreviousTokenId())
                    && session.getRotatedAt() != null
                    && session.getRotatedAt().plus(Duration.ofSeconds(30)).isAfter(now);
            if (concurrent) return RefreshResult.concurrent(session);

            revoke(session, now);
            auditLogsService.log(LogType.SESSION_REUSE, userId, Map.of("sessionId", session.getId()));
            return RefreshResult.rejected();
        }

        User user = userService.findActiveUser(userId).orElse(null);
        if (user == null || user.getTokenVersion() != tokenVersion) {
            revoke(session, now);
            return RefreshResult.rejected();
        }

        session.setPreviousTokenId(session.getCurrentTokenId());
        session.setCurrentTokenId(UUID.randomUUID());
        session.setRotatedAt(now);
        session.setLastUsedAt(now);
        session.setUserAgent(Utils.shorten(userAgent, 255));
        return RefreshResult.rotated(session);
    }

    public boolean isRevoked(UUID sessionId) {
        return revoked.containsKey(sessionId);
    }

    public boolean isActive(Session session, LocalDateTime now) {
        int days = session.isRemember() ? maxDaysRemember : maxDays;
        return session.getRotatedAt() == null && session.getCreatedAt().plusDays(days).isAfter(now);
    }

    public void revoke(Session session, LocalDateTime now) {
        session.setRevokedAt(now);
        revoked.put(session.getId(), now);
        sessionsRepository.save(session);
    }



}

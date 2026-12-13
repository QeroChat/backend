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
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
public class SessionsService {

    private final SessionsRepository sessionsRepository;
    private final RevokedSessions revokedSessions;
    private final AuditLogsService auditLogsService;
    private final UserService userService;
    private final int maxDays;
    private final int maxDaysRemember;
    private final Duration reuseGrace;
    private final int idleDays;

    public SessionsService(SessionsRepository sessionsRepository, RevokedSessions revokedSessions,
                           AuditLogsService auditLogsService, UserService userService,
                           @Value("${jwt.ttl.days:1}") int maxDays,
                           @Value("${jwt.ttl.remember.days:90}") int maxDaysRemember,
                           @Value("${qero.session.reuse-grace-seconds:30}") long reuseGraceSeconds,
                           @Value("${qero.session.idle-days:30}") int idleDays) {
        this.sessionsRepository = sessionsRepository;
        this.revokedSessions = revokedSessions;
        this.auditLogsService = auditLogsService;
        this.userService = userService;
        this.maxDays = maxDays;
        this.maxDaysRemember = maxDaysRemember;
        this.reuseGrace = Duration.ofSeconds(reuseGraceSeconds);
        this.idleDays = idleDays;
    }

    @Transactional
    public Session createNew(User user, boolean remember, String userAgent) {
        Session session = new Session();
        session.setUser(user);
        session.setRemember(remember);
        session.setUserAgent(cleanUserAgent(userAgent));
        session.setCurrentTokenId(UUID.randomUUID());
        session.setLastUsedAt(LocalDateTime.now());
        return sessionsRepository.saveAndFlush(session);
    }

    @Transactional
    public RefreshResult refresh(UUID sessionId, UUID tokenId, UUID userId, int tokenVersion, String userAgent) {
        Session session = sessionsRepository.findByIdForUpdate(sessionId).orElse(null);
        if (session == null || session.getRevokedAt() != null || !session.getUser().getId().equals(userId)) {
            return RefreshResult.rejected();
        }

        LocalDateTime now = LocalDateTime.now();
        if (!isActive(session, now)) {
            revokeInternal(List.of(session), now);
            return RefreshResult.rejected();
        }

        if (!tokenId.equals(session.getCurrentTokenId())) {
            boolean concurrent = tokenId.equals(session.getPreviousTokenId())
                    && session.getRotatedAt() != null
                    && session.getRotatedAt().plus(reuseGrace).isAfter(now);
            if (concurrent) return RefreshResult.concurrent(session);

            revokeInternal(List.of(session), now);
            Map<String, Object> meta = new HashMap<>();
            meta.put("sessionId", session.getId().toString());
            auditLogsService.log(LogType.SESSION_REUSE, userId, meta);
            return RefreshResult.rejected();
        }

        User user = userService.findActiveUser(userId).orElse(null);
        if (user == null || user.getTokenVersion() != tokenVersion) {
            revokeInternal(List.of(session), now);
            return RefreshResult.rejected();
        }

        session.setPreviousTokenId(session.getCurrentTokenId());
        session.setCurrentTokenId(UUID.randomUUID());
        session.setRotatedAt(now);
        session.setLastUsedAt(now);
        if (userAgent != null) session.setUserAgent(cleanUserAgent(userAgent));
        return RefreshResult.rotated(session);
    }

    public boolean isActive(Session session, LocalDateTime now) {
        int days = session.isRemember() ? maxDaysRemember : maxDays;
        return session.getRevokedAt() == null
                && session.getCreatedAt().plusDays(days).isAfter(now)
                && session.getLastUsedAt().plusDays(idleDays).isAfter(now);
    }

    // Aktivní relace konkrétního uživatele – změna hesla z ní vydá nový token pro aktuální zařízení.
    @Transactional(readOnly = true)
    public Optional<Session> findActive(UUID sessionId, UUID userId) {
        LocalDateTime now = LocalDateTime.now();
        return sessionsRepository.findById(sessionId)
                .filter(s -> s.getUser().getId().equals(userId))
                .filter(s -> isActive(s, now));
    }

    /*
     * Zrušení jedné relace – logout a „Odhlásit“ u zařízení v nastavení.
     * Kontrolujeme vlastníka, aby nešlo zrušit cizí relaci jen podle ID.
     * false = relace neexistuje nebo není jeho (controller pak vrátí 404, ať neprozradíme cizí ID).
     */
    @Transactional
    public boolean revoke(UUID sessionId, UUID userId) {
        Session session = sessionsRepository.findById(sessionId).orElse(null);
        if (session == null || !session.getUser().getId().equals(userId)) return false;
        if (session.getRevokedAt() == null) revokeInternal(List.of(session), LocalDateTime.now());
        return true;
    }

    /*
     * Zrušení všech relací uživatele kromě jedné – „Odhlásit ostatní zařízení“ a změna hesla
     * (aktuální zařízení zůstane přihlášené). keepSessionId může být null = zrušit všechny.
     * Vše v jedné transakci: buď se zruší všechny, nebo žádná.
     * Když se volá z jiné transakční metody (změna hesla), jen se k její transakci připojí
     * a cache se naplní až po commitu celé změny hesla.
     */
    @Transactional
    public int revokeAllExcept(UUID userId, UUID keepSessionId) {
        List<Session> sessions = sessionsRepository.findNotRevokedByUserId(userId).stream()
                .filter(s -> !s.getId().equals(keepSessionId))
                .toList();
        revokeInternal(sessions, LocalDateTime.now());
        return sessions.size();
    }

    @Transactional
    public void revokeAll(UUID userId) {
        revokeAllExcept(userId, null);
    }

    @Transactional(readOnly = true)
    public List<Session> listActive(UUID userId) {
        LocalDateTime now = LocalDateTime.now();
        return sessionsRepository.findNotRevokedByUserId(userId).stream()
                .filter(s -> isActive(s, now))
                .toList();
    }


    @Scheduled(cron = "0 30 3 * * *", zone = "Europe/Prague")
    @Transactional
    public void cleanUp() {
        LocalDateTime now = LocalDateTime.now();
        int deleted = sessionsRepository.deleteFinished(
                now.minusDays(7),
                now.minusDays(maxDaysRemember + 7L),
                now.minusDays(maxDays + 7L),
                now.minusDays(idleDays + 7L));
        if (deleted > 0) log.info("Deleted {} finished sessions", deleted);
    }

    private void revokeInternal(List<Session> sessions, LocalDateTime now) {
        if (sessions.isEmpty()) return;
        sessions.forEach(s -> s.setRevokedAt(now));
        sessionsRepository.saveAll(sessions);
        revokedSessions.revokeAfterCommit(sessions.stream().map(Session::getId).toList());
    }

    private static String cleanUserAgent(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) return null;
        return Utils.shorten(userAgent, 255);
    }
}

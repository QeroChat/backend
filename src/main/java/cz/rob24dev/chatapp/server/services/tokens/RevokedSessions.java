/*
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.services.tokens;

import cz.rob24dev.chatapp.server.repositories.SessionsRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
public class RevokedSessions {

    private final Map<UUID, Instant> revoked = new ConcurrentHashMap<>();
    private final SessionsRepository sessionsRepository;
    private final Duration tokenTtl;

    public RevokedSessions(SessionsRepository sessionsRepository,
                           @Value("${jwt.ttl.days:1}") long tokenTtlDays) {
        this.sessionsRepository = sessionsRepository;
        this.tokenTtl = Duration.ofDays(tokenTtlDays);
    }

    public boolean isRevoked(UUID sessionId) {
        return revoked.containsKey(sessionId);
    }

    public void revokeAfterCommit(Collection<UUID> sessionIds) {
        if (sessionIds.isEmpty()) return;
        List<UUID> ids = List.copyOf(sessionIds);
        Runnable add = () -> {
            Instant until = Instant.now().plus(tokenTtl);
            ids.forEach(id -> revoked.put(id, until));
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    add.run();
                }
            });
        } else {
            add.run();
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmUp() {
        List<UUID> ids = sessionsRepository.findIdsRevokedSince(LocalDateTime.now().minus(tokenTtl));
        Instant until = Instant.now().plus(tokenTtl);
        ids.forEach(id -> revoked.put(id, until));
        log.info("Loaded {} revoked sessions into cache", ids.size());
    }

    @Scheduled(fixedDelay = 600_000)
    public void cleanUp() {
        Instant now = Instant.now();
        revoked.values().removeIf(until -> until.isBefore(now));
    }
}

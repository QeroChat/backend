/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.websocket;

import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.UserStates;
import cz.rob24dev.chatapp.server.services.UserService;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
public class PresenceService {

    static final long OFFLINE_GRACE_MS = 5_000;

    private final UserService userService;
    private final NotificationService notificationService;
    private final WsSessionRegistry wsSessionRegistry;

    private final Object lock = new Object();
    private final Map<UUID, Set<String>> sessions = new HashMap<>();
    private final Map<UUID, ScheduledFuture<?>> pendingOffline = new HashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "presence-offline");
        thread.setDaemon(true);
        return thread;
    });

    public PresenceService(UserService userService, NotificationService notificationService, WsSessionRegistry wsSessionRegistry) {
        this.wsSessionRegistry = wsSessionRegistry;
        this.userService = userService;
        this.notificationService = notificationService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void resetOnStartup() {
        int reset = userService.resetAllFinalStates();
        if (reset > 0) log.info("Presence: {} uživatelů po startu přepnuto na OFFLINE", reset);
    }

    public void connected(UUID userId, String sessionId) {
        synchronized (lock) {
            ScheduledFuture<?> pending = pendingOffline.remove(userId);
            if (pending != null) pending.cancel(false);
            sessions.computeIfAbsent(userId, _ -> new HashSet<>()).add(sessionId);
        }
        refresh(userId);
    }

    public void disconnected(UUID userId, String sessionId) {
        synchronized (lock) {
            Set<String> userSessions = sessions.get(userId);
            if (userSessions == null || !userSessions.remove(sessionId)) return;
            if (!userSessions.isEmpty()) return;
            sessions.remove(userId);
            pendingOffline.put(userId, scheduler.schedule(() -> {
                synchronized (lock) {
                    pendingOffline.remove(userId);
                }
                refresh(userId);
            }, OFFLINE_GRACE_MS, TimeUnit.MILLISECONDS));
        }
    }

    public boolean isOnline(UUID userId) {
        synchronized (lock) {
            return sessions.containsKey(userId) || pendingOffline.containsKey(userId);
        }
    }

    public boolean refresh(UUID userId) {
        boolean changed;
        try {
            synchronized (lock) {
                User user = userService.findActiveUser(userId).orElse(null);
                if (user == null) return false;
                boolean connected = sessions.containsKey(userId) || pendingOffline.containsKey(userId);
                UserStates.UserState target = connected ? user.getSelectedStateOrDefault() : UserStates.UserState.OFFLINE;
                changed = userService.updateFinalState(userId, target);
            }
        } catch (Exception e) {
            log.warn("Presence: nepodařilo se přepočítat stav uživatele {}: {}", userId, e.getMessage());
            return false;
        }
        if (changed) notificationService.notify(EventType.UPDATE_PROFILE, Map.of("userId", userId));
        return changed;
    }

    public void disconnectAll(UUID userId, boolean forget) {
        Runnable action = () -> {
            List<String> toClose;
            synchronized (lock) {
                Set<String> userSessions = sessions.get(userId);
                toClose = userSessions == null ? List.of() : new ArrayList<>(userSessions);
                if (forget) {
                    sessions.remove(userId);
                    ScheduledFuture<?> pending = pendingOffline.remove(userId);
                    if (pending != null) pending.cancel(false);
                }
            }
            toClose.forEach(wsSessionRegistry::close);
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    @PreDestroy
    void shutdown() {
        scheduler.shutdownNow();
    }
}

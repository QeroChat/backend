/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.websocket.events;

import cz.rob24dev.chatapp.server.websocket.PresenceService;
import cz.rob24dev.chatapp.server.websocket.dto.UserPrincipal;
import org.springframework.context.ApplicationListener;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionConnectedEvent;

@Component
public class SessionConnectedListener implements ApplicationListener<SessionConnectedEvent> {

    private final PresenceService presenceService;

    public SessionConnectedListener(PresenceService presenceService) {
        this.presenceService = presenceService;
    }

    @Override
    public void onApplicationEvent(SessionConnectedEvent event) {
        if (!(event.getUser() instanceof UserPrincipal(java.util.UUID uuid))) return;
        String sessionId = SimpMessageHeaderAccessor.getSessionId(event.getMessage().getHeaders());
        if (sessionId == null) return;
        presenceService.connected(uuid, sessionId);
    }
}

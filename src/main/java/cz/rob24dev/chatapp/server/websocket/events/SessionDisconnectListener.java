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
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

@Component
public class SessionDisconnectListener implements ApplicationListener<SessionDisconnectEvent> {

    private final PresenceService presenceService;

    public SessionDisconnectListener(PresenceService presenceService) {
        this.presenceService = presenceService;
    }

    @Override
    public void onApplicationEvent(SessionDisconnectEvent event) {
        if (!(event.getUser() instanceof UserPrincipal(java.util.UUID uuid))) return;
        presenceService.disconnected(uuid, event.getSessionId());
    }
}

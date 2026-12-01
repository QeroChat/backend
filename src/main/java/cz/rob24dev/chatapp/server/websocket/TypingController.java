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

import cz.rob24dev.chatapp.server.services.ChatService;
import cz.rob24dev.chatapp.server.websocket.dto.UserPrincipal;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Controller;

import java.security.Principal;
import java.util.Map;
import java.util.UUID;

@Controller
public class TypingController {

    private final NotificationService notificationService;
    private final ChatService chatService;

    public TypingController(NotificationService notificationService, ChatService chatService) {
        this.notificationService = notificationService;
        this.chatService = chatService;
    }

    @MessageMapping("/chat/{chatId}/typing")
    public void setTyping(@Payload @DestinationVariable UUID chatId, Principal principal, boolean isTyping) {
        if (!(principal instanceof UserPrincipal(UUID uuid))) return;
        if (!chatService.canWriteToChat(uuid, chatId)) return;
        notificationService.notify(EventType.CHAT_SET_TYPING, Map.of("chatId", chatId, "userId", uuid, "isTyping", isTyping));
    }

}

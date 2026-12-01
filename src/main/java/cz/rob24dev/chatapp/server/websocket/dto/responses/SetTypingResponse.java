/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.websocket.dto.responses;

import lombok.Data;

import java.util.UUID;

@Data
public class SetTypingResponse {

    String type = "typing";
    UUID chatId;
    UUID userId;
    boolean isTyping;

    public SetTypingResponse(UUID chatId, UUID userId, boolean isTyping) {
        this.chatId = chatId;
        this.userId = userId;
        this.isTyping = isTyping;
    }
}

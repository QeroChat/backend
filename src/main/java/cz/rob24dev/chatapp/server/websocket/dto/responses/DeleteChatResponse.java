/*
 *
 * Copyright (c) 2026 Robert Darvaš. All rights reserved.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.websocket.dto.responses;

import lombok.Data;

import java.util.UUID;

@Data
public class DeleteChatResponse {

    private String type = "chat_deleted";
    private UUID chatId;
    public DeleteChatResponse(UUID chatId) {
        this.chatId = chatId;
    }
}

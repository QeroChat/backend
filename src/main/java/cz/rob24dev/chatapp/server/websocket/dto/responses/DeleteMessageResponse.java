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
public class DeleteMessageResponse {

    String type = "message_deleted";
    UUID chatId;
    UUID messageId;

    public DeleteMessageResponse(UUID chatId, UUID messageId) {
        this.chatId = chatId;
        this.messageId = messageId;
    }
}

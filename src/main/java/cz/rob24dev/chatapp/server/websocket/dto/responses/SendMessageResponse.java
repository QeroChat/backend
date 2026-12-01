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

import cz.rob24dev.chatapp.server.dto.MessageDto;
import lombok.Data;

import java.util.UUID;

@Data
public class SendMessageResponse {

    String type = "message";
    UUID authorId;
    UUID chatId;
    MessageDto message;

    public SendMessageResponse(UUID authorId, UUID chatId, MessageDto message) {
        this.authorId = authorId;
        this.message = message;
        this.chatId = chatId;
    }
}

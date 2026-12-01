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

import cz.rob24dev.chatapp.server.dto.ChatDto;
import lombok.Data;

@Data
public class CreateChatResponse {

    private String type = "chat_created";
    private ChatDto chat;

    public CreateChatResponse(ChatDto chat) {
        this.chat = chat;
    }
}

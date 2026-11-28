/*
 *
 * Copyright (c) 2026 Robert Darvaš. All rights reserved.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.websocket.dto.responses;

import cz.rob24dev.chatapp.server.dto.ChatDto;
import lombok.Data;

@Data
public class EditChatResponse {

    String type = "chat_updated";
    ChatDto chat;
    public EditChatResponse(ChatDto chat) {
        this.chat = chat;
    }
}

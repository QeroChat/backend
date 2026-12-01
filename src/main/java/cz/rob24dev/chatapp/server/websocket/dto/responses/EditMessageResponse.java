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
public class EditMessageResponse {

    String type = "message_edited";
    UUID chatId;
    UUID messageId;
    String text;

    public EditMessageResponse(UUID chatId, UUID messageId, String text) {
        this.chatId = chatId;
        this.messageId = messageId;
        this.text = text;
    }
}

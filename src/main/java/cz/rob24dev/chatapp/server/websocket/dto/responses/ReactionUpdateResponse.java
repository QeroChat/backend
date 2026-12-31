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

import cz.rob24dev.chatapp.server.dto.ReactionDto;
import lombok.Data;

import java.util.List;
import java.util.UUID;

@Data
public class ReactionUpdateResponse {

    String type = "message_reaction";
    UUID chatId;
    UUID messageId;
    UUID userId;
    String emoji;
    String action;
    List<ReactionDto> reactions;

    public ReactionUpdateResponse(UUID chatId, UUID messageId, UUID userId, String emoji, String action, List<ReactionDto> reactions) {
        this.chatId = chatId;
        this.messageId = messageId;
        this.userId = userId;
        this.emoji = emoji;
        this.action = action;
        this.reactions = reactions;
    }
}

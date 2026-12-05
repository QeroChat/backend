/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.dto;

import cz.rob24dev.chatapp.server.models.conversation.Message;

import java.time.LocalDateTime;
import java.util.UUID;

public record MessageDto(
        UUID id,
        ReplyDto replyTo,
        UUID authorId,
        String text,
        LocalDateTime createdAt,
        boolean edited
) {

    public static MessageDto from(Message m, ReplyDto replyDto) {
        return new MessageDto(
                m.getId(),
                replyDto,
                m.getAuthor().getId(),
                m.getText(),
                m.getCreatedAt(),
                m.isEdited()
        );
    }
}

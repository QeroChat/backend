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
import java.util.List;
import java.util.UUID;

public record MessageDto(
        UUID id,
        ReplyDto replyTo,
        UUID authorId,
        String text,
        LocalDateTime createdAt,
        boolean edited,
        List<ReactionDto> reactions,
        List<AttachmentDto> attachments
) {

    public static MessageDto from(Message m, ReplyDto replyDto) {
        return from(m, replyDto, List.of(), List.of());
    }

    public static MessageDto from(Message m, ReplyDto replyDto, List<ReactionDto> reactions, List<AttachmentDto> attachments) {
        return new MessageDto(
                m.getId(),
                replyDto,
                m.getAuthor().getId(),
                m.getText(),
                m.getCreatedAt(),
                m.isEdited(),
                reactions == null ? List.of() : reactions,
                attachments == null ? List.of() : attachments
        );
    }
}

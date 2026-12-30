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

import cz.rob24dev.chatapp.server.models.conversation.MessageAttachment;
import cz.rob24dev.chatapp.server.services.FileService;

import java.util.UUID;

public record AttachmentDto(
        UUID id,
        String fileName,
        String contentType,
        long sizeBytes,
        String url,
        boolean encrypted,
        boolean risky
) {
    public static AttachmentDto from(MessageAttachment a) {
        return new AttachmentDto(
                a.getId(),
                a.getFileName(),
                a.getContentType(),
                a.getSizeBytes(),
                "/v1/conversations/" + a.getChat().getId() + "/attachments/" + a.getId(),
                a.isEncrypted(),
                FileService.isRiskyFile(a.getFileName())
        );
    }
}

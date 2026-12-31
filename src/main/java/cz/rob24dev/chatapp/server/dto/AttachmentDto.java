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
        boolean risky,
        Integer width,
        Integer height,
        String thumbnailUrl
) {
    public static AttachmentDto from(MessageAttachment a) {
        String baseUrl = "/v1/conversations/" + a.getChat().getId() + "/attachments/" + a.getId();
        boolean hasThumb = a.getThumbObjectName() != null && !a.getThumbObjectName().isBlank();
        return new AttachmentDto(
                a.getId(),
                a.getFileName(),
                a.getContentType(),
                a.getSizeBytes(),
                baseUrl,
                a.isEncrypted(),
                a.isRisky() || FileService.isRiskyFile(a.getFileName()),
                a.getWidth(),
                a.getHeight(),
                hasThumb ? baseUrl + "?thumb=1" : null
        );
    }
}

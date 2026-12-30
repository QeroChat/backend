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

import cz.rob24dev.chatapp.server.exceptions.ResourceNotFoundException;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.conversation.Chat;
import cz.rob24dev.chatapp.server.models.conversation.Contact;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDateTime;
import java.util.UUID;

public record ChatDto (
        @NotNull UUID id,
        @NotNull UUID contactId,
        String name,
        boolean global,
        int unread,
        String icon,
        LocalDateTime lastMessageAt
) {

    public static ChatDto from(Chat ch, User requestor, int unread) {
        return from(ch, requestor, unread, null);
    }

    public static ChatDto from(Chat ch, User requestor, int unread, LocalDateTime lastMessageAt) {
        UUID contactId = null;
        for (Contact contact : requestor.getUserContacts()) {
            if (contact.getContactChats().stream().anyMatch(c -> c.getId().equals(ch.getId()))) contactId = contact.getId();
        }
        if (contactId == null) throw new ResourceNotFoundException("Kontakt nebyl nalezen");

        return new ChatDto(
                ch.getId(),
                contactId,
                ch.getName(),
                ch.isGlobal(),
                unread,
                ch.getIconUrl(),
                lastMessageAt
        );
    }
}

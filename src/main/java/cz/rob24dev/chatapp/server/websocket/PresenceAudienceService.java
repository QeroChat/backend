/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.websocket;

import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.conversation.Contact;
import cz.rob24dev.chatapp.server.repositories.ContactRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class PresenceAudienceService {

    private final ContactRepository contactRepository;

    public PresenceAudienceService(ContactRepository contactRepository) {
        this.contactRepository = contactRepository;
    }

    @Transactional(readOnly = true)
    public List<UUID> audienceOf(UUID userId) {
        List<UUID> audience = new ArrayList<>();
        audience.add(userId);
        for (Contact contact : contactRepository.findContactsByHolderId(userId)) {
            User other = contact.getContactUser();
            if (other == null || other.isDeleted()) continue;
            if (contact.isBlocked() || contact.isBlockedMe() || contact.isRemoved() || contact.isRemovedMe()) continue;
            audience.add(other.getId());
        }
        return audience;
    }

    @Transactional(readOnly = true)
    public List<UUID> allContactsOf(UUID userId) {
        List<UUID> audience = new ArrayList<>();
        for (Contact contact : contactRepository.findContactsByHolderId(userId)) {
            User other = contact.getContactUser();
            if (other != null && !other.isDeleted()) audience.add(other.getId());
        }
        return audience;
    }
}

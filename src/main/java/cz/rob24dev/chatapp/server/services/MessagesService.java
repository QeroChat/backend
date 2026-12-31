/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.services;

import cz.rob24dev.chatapp.server.models.conversation.Chat;
import cz.rob24dev.chatapp.server.models.conversation.Message;
import cz.rob24dev.chatapp.server.repositories.MessagesRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.*;

@Service
public class MessagesService {

    private final MessagesRepository messagesRepository;

    public MessagesService(MessagesRepository messagesRepository) {
        this.messagesRepository = messagesRepository;
    }

    public List<Message> getMessagesByChatAndCreatedAtBefore(Chat chat, LocalDateTime before, Pageable pageable) {
        return messagesRepository.findByChatAndCreatedAtBeforeOrderByCreatedAtDesc(chat, before, pageable);
    }

    public List<Message> getMessagesByChat(Chat chat, Pageable pageable) {
        return messagesRepository.findByChatOrderByCreatedAtDesc(chat, pageable);
    }

    public Optional<Message> getMessageById(UUID msgId) {
        return messagesRepository.findMessageById(msgId);
    }

    public List<Message> getAllMessagesWithIds(Iterable<UUID> ids) {
        return messagesRepository.findAllById(ids);
    }

    public Map<UUID, LocalDateTime> getLastMessageAtByChatIds(Collection<UUID> chatIds) {
        if (chatIds == null || chatIds.isEmpty()) return Map.of();
        Map<UUID, LocalDateTime> map = new HashMap<>();
        for (Object[] row : messagesRepository.findLastMessageAtByChatIds(chatIds)) {
            map.put((UUID) row[0], (LocalDateTime) row[1]);
        }
        return map;
    }

    public void save(Message message) {
        messagesRepository.save(message);
    }

    public void delete(Message message) {
        messagesRepository.delete(message);
    }
}

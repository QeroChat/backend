/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.repositories;

import cz.rob24dev.chatapp.server.models.conversation.Chat;
import cz.rob24dev.chatapp.server.models.conversation.Message;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MessagesRepository extends JpaRepository<Message, UUID> {

    List<Message> findByChatAndCreatedAtBeforeOrderByCreatedAtDesc(Chat chat, LocalDateTime createdAtBefore, Pageable pageable);

    List<Message> findByChatOrderByCreatedAtDesc(Chat chat, Pageable pageable);

    Optional<Message> findMessageById(UUID id);

    @Query("""
        select m.chat.id, max(m.createdAt)
        from Message m
        where m.chat.id in :chatIds
        group by m.chat.id
    """)
    List<Object[]> findLastMessageAtByChatIds(@Param("chatIds") Collection<UUID> chatIds);
}

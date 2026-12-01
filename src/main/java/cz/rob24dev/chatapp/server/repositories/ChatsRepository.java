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

import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.conversation.Chat;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ChatsRepository extends JpaRepository<Chat, UUID> {

    Optional<Chat> findChatByActorsContainsAndId(User user, UUID id);
    @Query("""
        select distinct ch
        from Contact c
        join c.contactChats ch
        left join fetch ch.actors
        where c.holder.id = :userId
    """)
    List<Chat> findChatsOfUserWithActors(@Param("userId") UUID userId);

    boolean existsByIdAndActors_Id(UUID chatId, UUID userId);

    @Query("select count(ch) from Chat ch where ch.iconUrl like :pattern")
    long countUsingIcon(@Param("pattern") String pattern);

    @Query("select ch.iconUrl from Chat ch where ch.iconUrl is not null")
    List<String> findAllIconUrls();
}

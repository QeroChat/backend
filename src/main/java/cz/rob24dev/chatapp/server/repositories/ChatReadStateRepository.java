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

import cz.rob24dev.chatapp.server.models.conversation.ChatReadState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ChatReadStateRepository extends JpaRepository<ChatReadState, Long> {

    @Modifying
    @Query("update ChatReadState r set r.lastReadAt = :at where r.chat.id = :chatId and r.user.id = :userId")
    int markRead(@Param("chatId") UUID chatId, @Param("userId") UUID userId, @Param("at") LocalDateTime at);


    @Query("""
        select m.chat.id, count(m)
        from Message m
        left join ChatReadState r on r.chat.id = m.chat.id and r.user.id = :userId
        where m.chat.id in :chatIds
          and m.author.id <> :userId
          and (r.lastReadAt is null or m.createdAt > r.lastReadAt)
        group by m.chat.id
    """)
    List<Object[]> countUnread(@Param("userId") UUID userId, @Param("chatIds") Collection<UUID> chatIds);
}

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

import cz.rob24dev.chatapp.server.models.conversation.MessageReaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MessageReactionsRepository extends JpaRepository<MessageReaction, UUID> {

    @Query("""
        select r
        from MessageReaction r
        join fetch r.user
        where r.message.id in :messageIds
        order by r.createdAt asc
    """)
    List<MessageReaction> findByMessageIdIn(@Param("messageIds") Collection<UUID> messageIds);

    @Query("""
        select r
        from MessageReaction r
        join fetch r.user
        where r.message.id = :messageId
        order by r.createdAt asc
    """)
    List<MessageReaction> findByMessageId(@Param("messageId") UUID messageId);

    Optional<MessageReaction> findByMessage_IdAndUser_IdAndEmojiHash(UUID messageId, UUID userId, String emojiHash);

    long countByMessage_IdAndUser_Id(UUID messageId, UUID userId);

    @Query("select count(distinct r.emojiHash) from MessageReaction r where r.message.id = :messageId")
    long countDistinctEmojis(@Param("messageId") UUID messageId);
}

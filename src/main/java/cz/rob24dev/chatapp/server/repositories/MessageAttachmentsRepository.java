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

import cz.rob24dev.chatapp.server.models.conversation.MessageAttachment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MessageAttachmentsRepository extends JpaRepository<MessageAttachment, UUID> {

    Optional<MessageAttachment> findByIdAndChat_Id(UUID id, UUID chatId);

    List<MessageAttachment> findByMessage_IdIn(Collection<UUID> messageIds);

    List<MessageAttachment> findByMessage_Id(UUID messageId);

    List<MessageAttachment> findByChat_Id(UUID chatId);

    List<MessageAttachment> findByIdInAndChat_IdAndMessageIsNull(Collection<UUID> ids, UUID chatId);

    List<MessageAttachment> findByMessageIsNullAndCreatedAtBefore(LocalDateTime before);

    @Query("select a.objectName from MessageAttachment a")
    List<String> findAllObjectNames();

    @Query("select a.thumbObjectName from MessageAttachment a where a.thumbObjectName is not null")
    List<String> findAllThumbObjectNames();

    @Query("select count(a) from MessageAttachment a where a.objectName = :objectName or a.thumbObjectName = :objectName")
    long countByObjectName(@Param("objectName") String objectName);
}

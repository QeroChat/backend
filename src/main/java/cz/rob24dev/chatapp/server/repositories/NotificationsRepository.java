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

import cz.rob24dev.chatapp.server.models.notifications.Notification;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface NotificationsRepository extends JpaRepository<Notification, UUID> {

    List<Notification> findByRecipient_IdOrderByCreatedAtDesc(UUID recipientId, Pageable pageable);

    List<Notification> findByRecipient_IdAndReadFalseOrderByCreatedAtDesc(UUID recipientId, Pageable pageable);

    Optional<Notification> findByIdAndRecipient_Id(UUID id, UUID recipientId);

    long countByRecipient_IdAndReadFalse(UUID recipientId);

    @Modifying
    @Query("update Notification n set n.read = true where n.recipient.id = :recipientId and n.read = false")
    int markAllRead(@Param("recipientId") UUID recipientId);

    @Modifying
    @Query("update Notification n set n.read = true where n.id = :id and n.recipient.id = :recipientId")
    int markOneRead(@Param("id") UUID id, @Param("recipientId") UUID recipientId);

    @Modifying
    @Query("update Notification n set n.read = true where n.recipient.id = :recipientId and n.chatId = :chatId and n.read = false")
    int markReadByChat(@Param("recipientId") UUID recipientId, @Param("chatId") UUID chatId);

    void deleteByRecipient_Id(UUID recipientId);
}

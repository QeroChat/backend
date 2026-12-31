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

import cz.rob24dev.chatapp.server.models.notifications.NotificationDevice;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface NotificationDevicesRepository extends JpaRepository<NotificationDevice, UUID> {

    List<NotificationDevice> findByUser_IdOrderByLastSeenAtDesc(UUID userId);

    List<NotificationDevice> findByUser_IdAndEnabledTrue(UUID userId);

    Optional<NotificationDevice> findByTokenHash(String tokenHash);

    Optional<NotificationDevice> findByIdAndUser_Id(UUID id, UUID userId);

    void deleteByUser_Id(UUID userId);
}

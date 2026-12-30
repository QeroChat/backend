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

import cz.rob24dev.chatapp.server.models.notifications.NotificationDevice;

import java.time.LocalDateTime;
import java.util.UUID;

public record NotificationDeviceDto(
        UUID id,
        String platform,
        String deviceName,
        boolean enabled,
        LocalDateTime createdAt,
        LocalDateTime lastSeenAt
) {
    public static NotificationDeviceDto from(NotificationDevice d) {
        return new NotificationDeviceDto(
                d.getId(),
                d.getPlatform().name(),
                d.getDeviceName(),
                d.isEnabled(),
                d.getCreatedAt(),
                d.getLastSeenAt()
        );
    }
}

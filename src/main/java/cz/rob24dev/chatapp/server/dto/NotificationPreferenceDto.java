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

import cz.rob24dev.chatapp.server.models.notifications.NotificationPreference;

import java.time.LocalDateTime;

public record NotificationPreferenceDto(
        boolean messagesEnabled,
        boolean reactionsEnabled,
        boolean friendRequestsEnabled,
        boolean includePreview,
        LocalDateTime mutedUntil
) {
    public static NotificationPreferenceDto from(NotificationPreference p) {
        return new NotificationPreferenceDto(
                p.isMessagesEnabled(),
                p.isReactionsEnabled(),
                p.isFriendRequestsEnabled(),
                p.isIncludePreview(),
                p.getMutedUntil()
        );
    }

    public static NotificationPreferenceDto defaults() {
        return new NotificationPreferenceDto(true, true, true, true, null);
    }
}

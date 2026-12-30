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

import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.conversation.Contact;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public record ContactDto(
        @NotNull UUID id,
        @NotNull UUID userId,
        String name,
        String avatarUrl,
        String bannerUrl,
        List<BadgeDto> badges,
        LocalDateTime memberSince,
        String status,
        String statusText,
        boolean blocked,
        boolean blockedMe,
        boolean removed,
        boolean removedMe,
        boolean deleted,
        LocalDateTime lastMessageAt
) {

    public static ContactDto from(Contact c) {
        return from(c, null);
    }

    public static ContactDto from(Contact c, LocalDateTime lastMessageAt) {
        User u = c.getContactUser();
        boolean hideState = u.isDeleted() || c.isBlocked() || c.isBlockedMe() || c.isRemoved() || c.isRemovedMe();
        return new ContactDto(
                c.getId(),
                u.getId(),
                u.getName(),
                u.getAvatarUrl(),
                u.getBannerUrl(),
                u.getUserBadges().stream().map(BadgeDto::from).toList(),
                u.getMemberSince(),
                hideState || u.getFinalState() == null ? "OFFLINE" : u.getFinalState().name(),
                hideState ? null : u.getStateText(),
                c.isBlocked(),
                c.isBlockedMe(),
                c.isRemoved(),
                c.isRemovedMe(),
                u.isDeleted(),
                lastMessageAt
        );
    }
}

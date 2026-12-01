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

import com.fasterxml.jackson.annotation.JsonInclude;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.utils.FriendCodes;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public record UserDto(
        @NotNull UUID id,
        String name,
        String avatarUrl,
        String bannerUrl,
        List<BadgeDto> badges,
        LocalDateTime memberSince,
        String status,
        String statusText,
        boolean deleted,
        @JsonInclude(JsonInclude.Include.NON_NULL) String friendCode
) {

    public static UserDto from(User u) {
        return create(u, u.getFinalState() == null ? "OFFLINE" : u.getFinalState().name(), null);
    }

    public static UserDto forSelf(User u) {
        return create(u, u.getSelectedStateOrDefault().name(), FriendCodes.format(u.getFriendCode()));
    }

    private static UserDto create(User u, String status, String friendCode) {
        return new UserDto(
                u.getId(),
                u.getName(),
                u.getAvatarUrl(),
                u.getBannerUrl(),
                u.getUserBadges().stream().map(BadgeDto::from).toList(),
                u.getMemberSince(),
                u.isDeleted() ? "OFFLINE" : status,
                u.getStateText(),
                u.isDeleted(),
                friendCode
        );
    }
}
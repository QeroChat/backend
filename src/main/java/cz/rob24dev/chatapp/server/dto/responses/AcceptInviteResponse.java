/*
 *
 * Copyright (c) 2026 Robert Darvaš. All rights reserved.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.dto.responses;

import cz.rob24dev.chatapp.server.dto.UserDto;

public record AcceptInviteResponse(String token, UserDto user, String email) {
}

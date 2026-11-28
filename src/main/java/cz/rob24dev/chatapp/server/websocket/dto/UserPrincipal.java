/*
 *
 * Copyright (c) 2026 Robert Darvaš. All rights reserved.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.websocket.dto;

import java.security.Principal;
import java.util.UUID;

public record UserPrincipal(UUID uuid) implements Principal {

    @Override
    public String getName() {
        return uuid.toString();
    }

}

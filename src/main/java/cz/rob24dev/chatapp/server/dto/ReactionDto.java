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

import java.util.List;
import java.util.UUID;

public record ReactionDto(
        String emoji,
        int count,
        boolean reactedByMe,
        List<UUID> userIds
) {
}

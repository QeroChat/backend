/*
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.dto;

import cz.rob24dev.chatapp.server.models.Session;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.UUID;

public record SessionDto(UUID id, String userAgent, OffsetDateTime createdAt, OffsetDateTime lastUsedAt, boolean current) {
    public static SessionDto from(Session s, UUID currentSessionId) {
        ZoneId zone = ZoneId.systemDefault();
        return new SessionDto(s.getId(), s.getUserAgent(),
                s.getCreatedAt().atZone(zone).toOffsetDateTime(),
                s.getLastUsedAt().atZone(zone).toOffsetDateTime(),
                s.getId().equals(currentSessionId));
    }
}
/*
 *
 * Copyright (c) 2026 Robert Darvaš. All rights reserved.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.websocket.events;

import cz.rob24dev.chatapp.server.websocket.EventType;

import java.util.Map;

public record NotificationEvent(EventType type, Map<String, Object> data) {
}

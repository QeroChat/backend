/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.websocket;

public enum EventType {
    CHAT_MESSAGE_SEND,
    CHAT_SET_TYPING,
    CHAT_MESSAGE_EDIT,
    CHAT_MESSAGE_DELETE,
    CHAT_CREATE,
    CHAT_EDIT,
    CHAT_REMOVE,
    REQUEST_CREATE,
    REQUEST_RESPONSE,
    USER_BLOCK,
    USER_UNBLOCK,
    REMOVE_FRIEND,
    UPDATE_PROFILE,
    FRIEND_ADDED,
    CHAT_MESSAGE_REACTION,
    NOTIFICATION_CREATED
}

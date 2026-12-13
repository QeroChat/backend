/*
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.services.tokens;

import cz.rob24dev.chatapp.server.models.Session;

public record RefreshResult(Status status, Session session) {
    public enum Status {
        ROTATED,
        CONCURRENT,
        REJECTED
    }

    public static RefreshResult rotated(Session s) {
        return new RefreshResult(Status.ROTATED, s);
    }

    public static RefreshResult concurrent(Session s) {
        return new RefreshResult(Status.CONCURRENT, s);
    }
    public static RefreshResult rejected() {
        return new RefreshResult(Status.REJECTED, null);
    }

    public boolean ok() {
        return status != Status.REJECTED;
    }
}
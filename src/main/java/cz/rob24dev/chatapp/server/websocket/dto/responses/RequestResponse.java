/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.websocket.dto.responses;

import lombok.Data;

@Data
public class RequestResponse {

    String type = "request_responded";
    long requestId;
    boolean accepted;

    public RequestResponse(long requestId, boolean accepted) {
        this.requestId = requestId;
        this.accepted = accepted;
    }
}

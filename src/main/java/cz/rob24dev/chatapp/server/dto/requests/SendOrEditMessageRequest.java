/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.dto.requests;

import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.UUID;

@Data
@NoArgsConstructor
public class SendOrEditMessageRequest {

    @Size(max = 1000)
    String text;
    UUID replyToId;
    @Size(max = 5)
    List<UUID> attachmentIds;

    public SendOrEditMessageRequest(String text, UUID replyToId) {
        this.text = text;
        this.replyToId = replyToId;
    }
}

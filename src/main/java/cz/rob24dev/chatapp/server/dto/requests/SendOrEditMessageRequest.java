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

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.UUID;

@Data
public class SendOrEditMessageRequest {

    @NotBlank
    @Size(max = 1000)
    String text;
    UUID replyToId;

    public SendOrEditMessageRequest(String text, UUID replyToId) {
        this.text = text;
        this.replyToId = replyToId;
    }
}

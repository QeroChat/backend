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
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.UUID;

@Data
public class CreateChatRequest {

    @NotNull
    UUID contactId;
    @NotBlank
    @Size(max = 40)
    String name;
    @Size(max = 255)
    String icon;

    public CreateChatRequest(UUID contactId, String name, String icon) {
        this.contactId = contactId;
        this.name = name;
        this.icon = icon;
    }
}

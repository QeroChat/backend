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

@Data
public class EditChatRequest {

    @Size(max = 40)
    @NotBlank String name;
    @Size(max = 255)
    String icon;

    public EditChatRequest(String name, String icon) {
        this.name = name;
        this.icon = icon;
    }
}

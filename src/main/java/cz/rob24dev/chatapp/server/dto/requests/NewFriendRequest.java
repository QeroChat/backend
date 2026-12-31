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

import java.util.UUID;

@Data
@NoArgsConstructor
public class NewFriendRequest {

    @Size(max = 20)
    private String code;

    private UUID contactId;

    public NewFriendRequest(String code) {
        this.code = code;
    }

    public NewFriendRequest(String code, UUID contactId) {
        this.code = code;
        this.contactId = contactId;
    }
}

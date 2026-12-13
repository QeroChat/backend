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
import lombok.ToString;

@Data
@ToString(exclude = {"password", "token"})
public class AcceptInviteRequest {

    @NotBlank @Size(max = 200)
    private String token;
    @NotBlank @Size(min = 3, max = 20)
    private String name;
    @NotBlank @Size(min = 6, max = 50)
    private String password;
    private boolean remember;
}

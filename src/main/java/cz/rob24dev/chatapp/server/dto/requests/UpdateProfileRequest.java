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
public class UpdateProfileRequest {
    @NotBlank
    @Size(min = 3, max = 20)
    String name;
    @Size(max = 255)
    String avatarUrl;
    @Size(max = 255)
    String bannerUrl;
    @NotBlank
    @Size(max = 10)
    String status;
    @Size(max = 100)
    String statusText;

    public UpdateProfileRequest(String name, String avatarUrl, String bannerUrl, String status, String statusText) {
        this.name =name;
        this.avatarUrl = avatarUrl;
        this.bannerUrl = bannerUrl;
        this.status = status;
        this.statusText = statusText;
    }
}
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

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class BetaSignUpRequest {
    @NotBlank
    @Email
    @Size(max = 255)
    private String email;
    private boolean agreeNews;

    @AssertTrue
    private boolean agreeTerms;
    @AssertTrue
    private boolean ageConfirmed;
    @NotBlank @Size(max = 20)
    private String termsVersion;

    @Size(max = 2048)
    private String captchaToken;
}

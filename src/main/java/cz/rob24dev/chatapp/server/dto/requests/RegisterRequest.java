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
import lombok.ToString;

@Data
@ToString(exclude = "password")
public class RegisterRequest {
    @NotBlank @Size(min = 3, max = 20)
    private String name;
    @NotBlank @Email @Size(max = 255)
    private String email;
    @NotBlank @Size(min = 6, max = 50)
    private String password;

    @AssertTrue
    private boolean agreeTerms;
    @AssertTrue
    private boolean ageConfirmed;
    private boolean agreeNews;
    private boolean remember;
    @NotBlank @Size(max = 20)
    private String termsVersion;

    @Size(max = 2048)
    private String captchaToken;
}

/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.models;

import lombok.Getter;

@Getter
public enum EmailType {

    RESET_PASSWORD("Obnova hesla", "reset-password.html"),
    BETA_VERIFY("Potvrzení o přihlášení do beta programu", "verify-beta.html"),
    BETA_INVITE("Tvoje pozvánka do bety", "beta-invite.html"),
    MAIL_VERIFY("Ověření emailu","verify-email.html");

    private final String subject;
    private final String fileName;

    EmailType(String subject, String fileName) {
        this.subject = subject;
        this.fileName = fileName;
    }

}

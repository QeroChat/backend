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

import com.fasterxml.jackson.annotation.JsonBackReference;
import cz.rob24dev.chatapp.server.config.DataEncryption;
import cz.rob24dev.chatapp.server.config.EncryptedStringConverter;
import cz.rob24dev.chatapp.server.utils.Utils;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.annotations.UuidGenerator;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Data
@Table(name = "beta_signs_up")
public class BetaSignUp {

    @Id
    @UuidGenerator
    private UUID id;
    @Column(nullable = false, length = 512)
    @Convert(converter = EncryptedStringConverter.class)
    private String email;
    @Column(unique = true, length = 64)
    private String emailHash;
    private boolean agreeNews;
    @Column(nullable = false, length = 20)
    private String termsVersion;
    @Column(nullable = false)
    private LocalDateTime signedUpAt;
    private LocalDateTime invitedAt;
    @ManyToOne
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JsonBackReference
    @JoinColumn(name = "beta_user_id")
    private User betaUser;

    @PrePersist
    @PreUpdate
    private void syncEmailHash() {
        if (this.email != null && DataEncryption.getInstance() != null) {
            this.emailHash = DataEncryption.getInstance().blindIndex("beta-email", Utils.normalizeEmail(this.email));
        }
    }
}

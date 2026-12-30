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


import com.fasterxml.jackson.annotation.JsonManagedReference;
import cz.rob24dev.chatapp.server.config.DataEncryption;
import cz.rob24dev.chatapp.server.config.EncryptedStringConverter;
import cz.rob24dev.chatapp.server.config.WebConfig;
import cz.rob24dev.chatapp.server.models.conversation.Contact;
import cz.rob24dev.chatapp.server.models.friends.FriendRequest;
import cz.rob24dev.chatapp.server.models.logs.LogType;
import cz.rob24dev.chatapp.server.services.AuditLogsService;
import cz.rob24dev.chatapp.server.utils.Utils;
import jakarta.annotation.Nullable;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UuidGenerator;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Entity
@Data
@Table(name = "users")
public class User {
    @Id
    @UuidGenerator
    private UUID id;
    @Column(nullable = false, length = 512)
    @Convert(converter = EncryptedStringConverter.class)
    private String name;
    @Column(nullable = false, length = 512)
    @Convert(converter = EncryptedStringConverter.class)
    private String email;
    @Column(unique = true, length = 64)
    private String emailHash;
    @Column(columnDefinition = "TEXT")
    private String passwordHash;
    private String avatarUrl;
    private String bannerUrl;
    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(
            name = "users_badges",
            joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "badge_id")
    )
    private List<Badge> userBadges = new ArrayList<>();
    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime memberSince;
    @Enumerated(EnumType.STRING)
    private UserStates.UserState finalState;
    @Nullable
    private UserStates.UserState userSelectedState;
    @Column(length = 512)
    @Convert(converter = EncryptedStringConverter.class)
    private String stateText;
    @OneToMany(mappedBy = "holder", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Contact> userContacts = new ArrayList<>();
    @OneToMany(mappedBy = "receiver", cascade = CascadeType.ALL, orphanRemoval = true)
    @JsonManagedReference("incoming")
    private List<FriendRequest> incomingRequests = new ArrayList<>();
    @OneToMany(mappedBy = "sender", cascade = CascadeType.ALL, orphanRemoval = true)
    @JsonManagedReference("outgoing")
    private List<FriendRequest> outgoingRequests = new ArrayList<>();
    private boolean sendNewsLetter;
    private boolean isDeleted;
    @Column(length = 8, unique = true)
    private String friendCode;
    @Column(nullable = false, columnDefinition = "int not null default 0")
    private int tokenVersion;

    public void invalidateTokens() {
        this.tokenVersion++;
    }

    public UserStates.UserState getSelectedStateOrDefault() {
        return userSelectedState == null ? UserStates.UserState.ONLINE : userSelectedState;
    }

    @PrePersist
    @PreUpdate
    private void syncEmailHash() {
        if (this.email != null && DataEncryption.getInstance() != null) {
            this.emailHash = DataEncryption.getInstance().blindIndex("user-email", Utils.normalizeEmail(this.email));
        }
    }

    public void setEmail(String newEmail, AuditLogsService auditLogsService) {
        auditLogsService.log(
                LogType.CHANGE_EMAIL,
                id,
                Map.of(
                        "old_email", email,
                        "new_email", newEmail)
        );
        this.email = Utils.normalizeEmail(newEmail);
        syncEmailHash();
    }

    public void setNewPassword(String newPassword, AuditLogsService auditLogsService, WebConfig webConfig) {
        String newPassHash = webConfig.passwordEncoder().encode(newPassword);
        auditLogsService.log(
                LogType.CHANGE_PASSWORD,
                id,
                null
        );
        this.passwordHash = newPassHash;
        invalidateTokens();
    }
}

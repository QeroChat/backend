/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.models.notifications;

import cz.rob24dev.chatapp.server.models.User;
import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Data
@NoArgsConstructor
@Table(name = "notification_preferences")
public class NotificationPreference {

    @Id
    private UUID userId;

    @OneToOne(optional = false, fetch = FetchType.LAZY)
    @MapsId
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(nullable = false)
    private boolean messagesEnabled = true;

    @Column(nullable = false)
    private boolean reactionsEnabled = true;

    @Column(nullable = false)
    private boolean friendRequestsEnabled = true;

    @Column(nullable = false)
    private boolean includePreview = true;

    private LocalDateTime mutedUntil;

    public NotificationPreference(User user) {
        this.user = user;
        this.userId = user.getId();
    }

    public boolean isMutedNow() {
        return mutedUntil != null && mutedUntil.isAfter(LocalDateTime.now());
    }
}

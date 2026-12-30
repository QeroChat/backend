/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.models.conversation;

import cz.rob24dev.chatapp.server.config.DataEncryption;
import cz.rob24dev.chatapp.server.config.EncryptedStringConverter;
import cz.rob24dev.chatapp.server.models.User;
import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.annotations.UuidGenerator;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Data
@NoArgsConstructor
@Table(
        name = "message_reactions",
        uniqueConstraints = @UniqueConstraint(columnNames = {"message_id", "user_id", "emoji_hash"}),
        indexes = @Index(columnList = "message_id")
)
public class MessageReaction {

    @Id
    @UuidGenerator
    private UUID id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "message_id", nullable = false)
    private Message message;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(nullable = false, length = 255)
    @Convert(converter = EncryptedStringConverter.class)
    private String emoji;

    @Column(name = "emoji_hash", nullable = false, length = 64)
    private String emojiHash;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public MessageReaction(Message message, User user, String emoji, String emojiHash) {
        this.message = message;
        this.user = user;
        this.emoji = emoji;
        this.emojiHash = emojiHash;
    }

    @PrePersist
    @PreUpdate
    private void syncEmojiHash() {
        if (this.emojiHash == null && this.emoji != null && DataEncryption.getInstance() != null) {
            this.emojiHash = DataEncryption.getInstance().blindIndex("reaction", this.emoji);
        }
    }
}

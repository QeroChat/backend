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
        name = "message_attachments",
        indexes = {
                @Index(columnList = "message_id"),
                @Index(columnList = "chat_id, created_at"),
                @Index(columnList = "object_name", unique = true)
        }
)
public class MessageAttachment {

    @Id
    @UuidGenerator
    private UUID id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "chat_id", nullable = false)
    private Chat chat;

    @ManyToOne(fetch = FetchType.LAZY)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "message_id")
    private Message message;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "uploader_id", nullable = false)
    private User uploader;

    @Column(name = "object_name", nullable = false, unique = true, length = 128)
    private String objectName;

    @Column(nullable = false, length = 512)
    @Convert(converter = EncryptedStringConverter.class)
    private String fileName;

    @Column(nullable = false, length = 128)
    private String contentType;

    @Column(nullable = false)
    private long sizeBytes;

    @Column(nullable = false)
    private boolean encrypted = true;

    @Column(nullable = false)
    private boolean risky = false;

    @Column
    private Integer width;

    @Column
    private Integer height;

    @Column(name = "thumb_object_name", unique = true, length = 128)
    private String thumbObjectName;

    @Column(name = "thumb_content_type", length = 64)
    private String thumbContentType;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;
}

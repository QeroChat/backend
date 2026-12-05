/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.controllers;

import cz.rob24dev.chatapp.server.dto.requests.SendOrEditMessageRequest;
import cz.rob24dev.chatapp.server.exceptions.ResourceNotFoundException;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.conversation.Message;
import cz.rob24dev.chatapp.server.exceptions.TooManyRequestsException;
import cz.rob24dev.chatapp.server.services.ChatService;
import cz.rob24dev.chatapp.server.services.RateLimitingService;
import cz.rob24dev.chatapp.server.services.MessagesService;
import cz.rob24dev.chatapp.server.services.UserService;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.UUID;

@RestController
@RequestMapping("/v1/conversations")
public class ConversationsController {

    private final ChatService chatService;
    private final UserService userService;
    private final MessagesService messagesService;
    private final RateLimitingService rateLimitingService;
    public ConversationsController(ChatService chatService, UserService userService, MessagesService messagesService, RateLimitingService rateLimitingService) {
        this.rateLimitingService = rateLimitingService;
        this.chatService = chatService;
        this.userService = userService;
        this.messagesService = messagesService;
    }

    @GetMapping("/{id}/messages")
    public ResponseEntity<?> getMessages(@Valid @PathVariable("id") UUID chatId,
                                         @Valid @RequestParam int limit,
                                         @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime before,
                                         @RequestAttribute("authenticatedUserId") UUID userId) {
        limit = Math.clamp(limit, 1,100);
        User user = userService.getUserById(userId);
        return ResponseEntity.status(HttpStatus.OK).body(chatService.getMessages(user, chatId, limit, before));
    }

    @PostMapping("/{id}/messages")
    public ResponseEntity<?> sendMessage(@PathVariable("id") UUID chatId,
                                         @Valid @RequestBody SendOrEditMessageRequest sendOrEditMessageRequest, @RequestAttribute("authenticatedUserId") UUID userId) {
        if(!rateLimitingService.tryConsumeMessage(userId)) throw new TooManyRequestsException("Píšeš moc rychle, chvilku počkej.");
        User user = userService.getUserById(userId);
        return ResponseEntity.ok().body(chatService.sendMessage(chatId, user, sendOrEditMessageRequest.getText(), sendOrEditMessageRequest.getReplyToId()));
    }

    @PatchMapping("{id}/messages/{msgId}")
    public ResponseEntity<?> editMessage(@PathVariable("id") UUID chatId, @PathVariable UUID msgId,
                                         @Valid @RequestBody SendOrEditMessageRequest sendOrEditMessageRequest, @RequestAttribute("authenticatedUserId") UUID userId) {
        if(!rateLimitingService.tryConsumeMessage(userId)) throw new TooManyRequestsException("Upravuješ moc rychle, chvilku počkej.");
        Message message = messagesService.getMessageById(msgId).orElseThrow(() -> new ResourceNotFoundException("Zpráva neexistuje."));
        return ResponseEntity.ok().body(chatService.editMessage(chatId, userId, message, sendOrEditMessageRequest));
    }

    @DeleteMapping("{id}/messages/{msgId}")
    public ResponseEntity<?> deleteMessage(@PathVariable("id") UUID chatId, @
            PathVariable UUID msgId, @RequestAttribute("authenticatedUserId") UUID userId) {
        Message message = messagesService.getMessageById(msgId).orElseThrow(() -> new ResourceNotFoundException("Zpráva neexistuje."));
        chatService.deleteMessage(chatId, userId, message);
        return ResponseEntity.ok().build();
    }
}

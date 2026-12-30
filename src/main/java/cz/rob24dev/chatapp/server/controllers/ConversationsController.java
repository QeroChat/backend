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

import cz.rob24dev.chatapp.server.dto.requests.ReactionRequest;
import cz.rob24dev.chatapp.server.dto.requests.SendOrEditMessageRequest;
import cz.rob24dev.chatapp.server.exceptions.ResourceNotFoundException;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.conversation.Message;
import cz.rob24dev.chatapp.server.exceptions.TooManyRequestsException;
import cz.rob24dev.chatapp.server.services.ChatService;
import cz.rob24dev.chatapp.server.services.FileService;
import cz.rob24dev.chatapp.server.services.MessageReactionService;
import cz.rob24dev.chatapp.server.services.RateLimitingService;
import cz.rob24dev.chatapp.server.services.MessagesService;
import cz.rob24dev.chatapp.server.services.UserService;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.UUID;

@RestController
@RequestMapping("/v1/conversations")
public class ConversationsController {

    private final ChatService chatService;
    private final UserService userService;
    private final MessagesService messagesService;
    private final RateLimitingService rateLimitingService;
    private final MessageReactionService messageReactionService;
    public ConversationsController(ChatService chatService,
                                   UserService userService,
                                   MessagesService messagesService,
                                   RateLimitingService rateLimitingService,
                                   MessageReactionService messageReactionService) {
        this.rateLimitingService = rateLimitingService;
        this.chatService = chatService;
        this.userService = userService;
        this.messagesService = messagesService;
        this.messageReactionService = messageReactionService;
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
        return ResponseEntity.ok().body(chatService.sendMessage(
                chatId,
                user,
                sendOrEditMessageRequest.getText(),
                sendOrEditMessageRequest.getReplyToId(),
                sendOrEditMessageRequest.getAttachmentIds()
        ));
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

    @PutMapping("/{id}/messages/{msgId}/reactions")
    public ResponseEntity<?> addReaction(@PathVariable("id") UUID chatId,
                                         @PathVariable("msgId") UUID msgId,
                                         @Valid @RequestBody ReactionRequest request,
                                         @RequestAttribute("authenticatedUserId") UUID userId) {
        if (!rateLimitingService.tryConsumeMessage(userId)) throw new TooManyRequestsException("Reaguješ moc rychle, chvilku počkej.");
        return ResponseEntity.ok(messageReactionService.addReaction(chatId, msgId, userId, request.getEmoji()));
    }

    @PostMapping("/{id}/messages/{msgId}/reactions/toggle")
    public ResponseEntity<?> toggleReaction(@PathVariable("id") UUID chatId,
                                            @Valid @RequestBody ReactionRequest request,
                                            @PathVariable("msgId") UUID msgId,
                                            @RequestAttribute("authenticatedUserId") UUID userId) {
        if (!rateLimitingService.tryConsumeMessage(userId)) throw new TooManyRequestsException("Reaguješ moc rychle, chvilku počkej.");
        return ResponseEntity.ok(messageReactionService.toggleReaction(chatId, msgId, userId, request.getEmoji()));
    }

    @DeleteMapping("/{id}/messages/{msgId}/reactions")
    public ResponseEntity<?> removeReaction(@PathVariable("id") UUID chatId,
                                            @PathVariable("msgId") UUID msgId,
                                            @RequestParam("emoji") String emoji,
                                            @RequestAttribute("authenticatedUserId") UUID userId) {
        return ResponseEntity.ok(messageReactionService.removeReaction(chatId, msgId, userId, emoji));
    }

    @PostMapping("/{id}/attachments")
    public ResponseEntity<?> uploadAttachment(@PathVariable("id") UUID chatId,
                                              @RequestParam("file") MultipartFile file,
                                              @RequestAttribute("authenticatedUserId") UUID userId) {
        if (!rateLimitingService.tryConsumeMessage(userId)) throw new TooManyRequestsException("Nahráváš moc rychle, chvilku počkej.");
        return ResponseEntity.ok(chatService.uploadAttachment(chatId, userId, file));
    }

    @GetMapping("/{id}/attachments/{attachmentId}")
    public ResponseEntity<byte[]> downloadAttachment(@PathVariable("id") UUID chatId,
                                                     @PathVariable("attachmentId") UUID attachmentId,
                                                     @RequestHeader(value = HttpHeaders.RANGE, required = false) String rangeHeader,
                                                     @RequestAttribute("authenticatedUserId") UUID userId) {
        ChatService.DownloadedAttachment file = chatService.downloadAttachment(chatId, attachmentId, userId);
        byte[] allBytes = file.bytes();
        int totalLen = allBytes.length;

        boolean risky = FileService.isRiskyFile(file.fileName()) || FileService.isRiskyContent(allBytes);
        String resolvedType = risky ? "application/octet-stream" : FileService.detectContentType(allBytes);
        boolean inlineAllowed = !risky && (FileService.isSafeInlineImage(resolvedType) || FileService.isStreamableMedia(resolvedType));
        MediaType mediaType;
        try {
            mediaType = risky ? MediaType.APPLICATION_OCTET_STREAM : MediaType.parseMediaType(resolvedType);
        } catch (Exception e) {
            mediaType = MediaType.APPLICATION_OCTET_STREAM;
        }
        ContentDisposition disposition = (inlineAllowed
                ? ContentDisposition.inline()
                : ContentDisposition.attachment())
                .filename(file.fileName(), StandardCharsets.UTF_8)
                .build();

        // Support single HTTP byte-range requests so in-app video/audio players can seek smoothly.
        if (rangeHeader != null && rangeHeader.startsWith("bytes=") && totalLen > 0) {
            String spec = rangeHeader.substring("bytes=".length()).split(",")[0].trim();
            int dash = spec.indexOf('-');
            if (dash >= 0) {
                try {
                    String startStr = spec.substring(0, dash).trim();
                    String endStr = spec.substring(dash + 1).trim();
                    int start;
                    int end;
                    if (startStr.isEmpty()) {
                        int suffix = Integer.parseInt(endStr);
                        start = Math.max(0, totalLen - suffix);
                        end = totalLen - 1;
                    } else {
                        start = Integer.parseInt(startStr);
                        end = endStr.isEmpty() ? totalLen - 1 : Math.min(Integer.parseInt(endStr), totalLen - 1);
                    }
                    if (start >= 0 && start < totalLen && end >= start) {
                        byte[] slice = Arrays.copyOfRange(allBytes, start, end + 1);
                        return ResponseEntity.status(HttpStatus.PARTIAL_CONTENT)
                                .contentType(mediaType)
                                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                                .header(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + totalLen)
                                .header(HttpHeaders.CONTENT_LENGTH, String.valueOf(slice.length))
                                .header("X-Content-Type-Options", "nosniff")
                                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
                                .body(slice);
                    }
                    return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                            .header(HttpHeaders.CONTENT_RANGE, "bytes */" + totalLen)
                            .build();
                } catch (NumberFormatException ignored) {
                    // Fall through to full response for malformed Range header.
                }
            }
        }

        return ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.CONTENT_LENGTH, String.valueOf(totalLen))
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
                .body(allBytes);
    }
}

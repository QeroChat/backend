/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.websocket;

import cz.rob24dev.chatapp.server.dto.ChatDto;
import cz.rob24dev.chatapp.server.dto.FriendRequestDto;
import cz.rob24dev.chatapp.server.dto.MessageDto;
import cz.rob24dev.chatapp.server.dto.NotificationDto;
import cz.rob24dev.chatapp.server.dto.ReactionDto;
import cz.rob24dev.chatapp.server.dto.UserDto;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.services.UserService;
import cz.rob24dev.chatapp.server.utils.Utils;
import cz.rob24dev.chatapp.server.websocket.dto.responses.*;
import cz.rob24dev.chatapp.server.websocket.events.NotificationEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@Slf4j
public class NotificationService {

    private final SimpMessagingTemplate messagingTemplate;
    private final UserService userService;
    private final PresenceAudienceService presenceAudienceService;
    private final ApplicationEventPublisher eventPublisher;

    public NotificationService(SimpMessagingTemplate messagingTemplate, UserService userService,
                               PresenceAudienceService presenceAudienceService, ApplicationEventPublisher eventPublisher) {
        this.messagingTemplate = messagingTemplate;
        this.userService = userService;
        this.presenceAudienceService = presenceAudienceService;
        this.eventPublisher = eventPublisher;
    }

    public void notify(EventType messageType, Map<String, Object> data) {
        if (data == null) return;
        eventPublisher.publishEvent(new NotificationEvent(messageType, data));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onNotification(NotificationEvent event) {
        try {
            send(event.type(), event.data());
        } catch (Exception e) {
            log.error("Failed to send WS notification {}", event.type(), e);
        }
    }

    private void send(EventType messageType, Map<String, Object> data) {
        UUID userId = Utils.getObjectFromMap(data, "userId", UUID.class);
        UUID chatId = Utils.getObjectFromMap(data, "chatId", UUID.class);
        UUID messageId;
        UUID byId;
        FriendRequestDto friendRequest;
        ChatDto chat;

        switch (messageType) {
            case CHAT_MESSAGE_SEND:
                MessageDto message = Utils.getObjectFromMap(data, "message", MessageDto.class);
                messagingTemplate.convertAndSend("/topic/chat/" + chatId, new SendMessageResponse(userId, chatId, message));
                break;
            case CHAT_SET_TYPING:
                boolean isTyping = Utils.getObjectFromMap(data, "isTyping", Boolean.class);
                messagingTemplate.convertAndSend("/topic/chat/" + chatId, new SetTypingResponse(chatId, userId, isTyping));
                break;
            case CHAT_MESSAGE_EDIT:
                messageId = Utils.getObjectFromMap(data, "messageId", UUID.class);
                String text = Utils.getObjectFromMap(data, "text", String.class);
                messagingTemplate.convertAndSend("/topic/chat/" + chatId, new EditMessageResponse(chatId, messageId, text));
                break;
            case CHAT_MESSAGE_DELETE:
                messageId = Utils.getObjectFromMap(data, "messageId", UUID.class);
                messagingTemplate.convertAndSend("/topic/chat/" + chatId, new DeleteMessageResponse(chatId, messageId));
                break;
            case USER_BLOCK:
                byId = Utils.getObjectFromMap(data, "byId", UUID.class);
                messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/blocked", Map.of("byId", byId, "type", "blocked"));
                break;
            case USER_UNBLOCK:
                byId = Utils.getObjectFromMap(data, "byId", UUID.class);
                messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/unblocked", Map.of("byId", byId, "type", "unblocked"));
                break;
            case REQUEST_CREATE:
                friendRequest = Utils.getObjectFromMap(data, "request", FriendRequestDto.class);
                messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/friend_request", Map.of("type", "friend_request", "request", friendRequest));
                break;
            case REQUEST_RESPONSE:
                friendRequest = Utils.getObjectFromMap(data, "request", FriendRequestDto.class);
                boolean accepted = Utils.getObjectFromMap(data, "accepted", Boolean.class);
                messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/request_responded", new RequestResponse(friendRequest.id(), accepted));
                break;
            case UPDATE_PROFILE: {
                User updatedUser = userService.findUserIncludingDeleted(userId).orElse(null);
                if (updatedUser == null) break;
                UpdateProfileResponse response = new UpdateProfileResponse(UserDto.from(updatedUser));
                List<UUID> audience = data.get("audience") instanceof List<?> list
                        ? list.stream().filter(UUID.class::isInstance).map(UUID.class::cast).toList()
                        : presenceAudienceService.audienceOf(userId);
                for (UUID presenceUserId : audience)
                    messagingTemplate.convertAndSendToUser(presenceUserId.toString(), "/queue/presence", response);
                break;
            }
            case CHAT_CREATE:
                chat = Utils.getObjectFromMap(data, "chat", ChatDto.class);
                messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/chats", new CreateChatResponse(chat));
                break;
            case CHAT_EDIT:
                chat = Utils.getObjectFromMap(data, "chat", ChatDto.class);
                messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/chats", new EditChatResponse(chat));
                break;
            case CHAT_REMOVE:
                messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/chats", new DeleteChatResponse(chatId));
                break;
            case REMOVE_FRIEND:
                byId = Utils.getObjectFromMap(data, "byId", UUID.class);
                messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/friend_removed", Map.of("type", "friend_removed", "userId", byId));
                break;
            case FRIEND_ADDED:
                String friendName = Utils.getObjectFromMap(data, "friendName", String.class);
                messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/request_responded",
                        Map.of("type", "friend_added", "friendName", friendName == null ? "" : friendName));
                break;
            case CHAT_MESSAGE_REACTION: {
                messageId = Utils.getObjectFromMap(data, "messageId", UUID.class);
                String emoji = Utils.getObjectFromMap(data, "emoji", String.class);
                String action = Utils.getObjectFromMap(data, "action", String.class);
                @SuppressWarnings("unchecked")
                List<ReactionDto> reactions = data.get("reactions") instanceof List<?> list
                        ? list.stream().filter(ReactionDto.class::isInstance).map(ReactionDto.class::cast).toList()
                        : List.of();
                messagingTemplate.convertAndSend("/topic/chat/" + chatId,
                        new ReactionUpdateResponse(chatId, messageId, userId, emoji, action, reactions));
                break;
            }
            case NOTIFICATION_CREATED: {
                NotificationDto notification = Utils.getObjectFromMap(data, "notification", NotificationDto.class);
                if (notification != null) {
                    messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/notifications",
                            Map.of("type", "notification", "notification", notification));
                }
                break;
            }
        }
    }
}

/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.services;

import cz.rob24dev.chatapp.server.config.DataEncryption;
import cz.rob24dev.chatapp.server.dto.ReactionDto;
import cz.rob24dev.chatapp.server.exceptions.BadRequestException;
import cz.rob24dev.chatapp.server.exceptions.ResourceNotFoundException;
import cz.rob24dev.chatapp.server.exceptions.UnauthorizedToOperateException;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.conversation.Chat;
import cz.rob24dev.chatapp.server.models.conversation.Contact;
import cz.rob24dev.chatapp.server.models.conversation.Message;
import cz.rob24dev.chatapp.server.models.conversation.MessageReaction;
import cz.rob24dev.chatapp.server.models.notifications.NotificationType;
import cz.rob24dev.chatapp.server.repositories.MessageReactionsRepository;
import cz.rob24dev.chatapp.server.repositories.MessagesRepository;
import cz.rob24dev.chatapp.server.utils.Utils;
import cz.rob24dev.chatapp.server.websocket.EventType;
import cz.rob24dev.chatapp.server.websocket.NotificationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class MessageReactionService {

    private static final int MAX_REACTIONS_PER_USER_PER_MESSAGE = 5;
    private static final int MAX_DISTINCT_EMOJIS_PER_MESSAGE = 20;

    private final MessageReactionsRepository reactionsRepository;
    private final MessagesRepository messagesRepository;
    private final ChatService chatService;
    private final ContactService contactService;
    private final UserService userService;
    private final DataEncryption dataEncryption;
    private final NotificationService notificationService;
    private final PushNotificationService pushNotificationService;

    public MessageReactionService(MessageReactionsRepository reactionsRepository,
                                  MessagesRepository messagesRepository,
                                  ChatService chatService,
                                  ContactService contactService,
                                  UserService userService,
                                  DataEncryption dataEncryption,
                                  NotificationService notificationService,
                                  PushNotificationService pushNotificationService) {
        this.reactionsRepository = reactionsRepository;
        this.messagesRepository = messagesRepository;
        this.chatService = chatService;
        this.contactService = contactService;
        this.userService = userService;
        this.dataEncryption = dataEncryption;
        this.notificationService = notificationService;
        this.pushNotificationService = pushNotificationService;
    }

    @Transactional
    public List<ReactionDto> addReaction(UUID chatId, UUID messageId, UUID userId, String rawEmoji) {
        String emoji = normalizeAndValidateEmoji(rawEmoji);
        User user = userService.getUserById(userId);
        Chat chat = chatService.getChatByActorsContainsAndId(userId, chatId);
        Message message = validateMessageAccess(chat, messageId, user);
        String hash = dataEncryption.blindIndex("reaction", emoji);

        if (reactionsRepository.findByMessage_IdAndUser_IdAndEmojiHash(messageId, userId, hash).isEmpty()) {
            insertReaction(message, user, emoji, hash);
            emitReactionEvent(chatId, messageId, userId, emoji, "added");
            notifyMessageAuthor(message, user, emoji);
        }
        return getReactionsForMessage(messageId, userId);
    }

    @Transactional
    public List<ReactionDto> removeReaction(UUID chatId, UUID messageId, UUID userId, String rawEmoji) {
        String emoji = normalizeAndValidateEmoji(rawEmoji);
        User user = userService.getUserById(userId);
        Chat chat = chatService.getChatByActorsContainsAndId(userId, chatId);
        validateMessageAccess(chat, messageId, user);
        String hash = dataEncryption.blindIndex("reaction", emoji);

        Optional<MessageReaction> existing = reactionsRepository.findByMessage_IdAndUser_IdAndEmojiHash(messageId, userId, hash);
        if (existing.isPresent()) {
            reactionsRepository.delete(existing.get());
            reactionsRepository.flush();
            emitReactionEvent(chatId, messageId, userId, emoji, "removed");
        }
        return getReactionsForMessage(messageId, userId);
    }

    @Transactional
    public Map<String, Object> toggleReaction(UUID chatId, UUID messageId, UUID userId, String rawEmoji) {
        String emoji = normalizeAndValidateEmoji(rawEmoji);
        User user = userService.getUserById(userId);
        Chat chat = chatService.getChatByActorsContainsAndId(userId, chatId);
        Message message = validateMessageAccess(chat, messageId, user);
        String hash = dataEncryption.blindIndex("reaction", emoji);

        Optional<MessageReaction> existing = reactionsRepository.findByMessage_IdAndUser_IdAndEmojiHash(messageId, userId, hash);
        boolean added;
        if (existing.isPresent()) {
            reactionsRepository.delete(existing.get());
            reactionsRepository.flush();
            added = false;
            emitReactionEvent(chatId, messageId, userId, emoji, "removed");
        } else {
            insertReaction(message, user, emoji, hash);
            added = true;
            emitReactionEvent(chatId, messageId, userId, emoji, "added");
            notifyMessageAuthor(message, user, emoji);
        }
        return Map.of("added", added, "reactions", getReactionsForMessage(messageId, userId));
    }

    @Transactional(readOnly = true)
    public Map<UUID, List<ReactionDto>> getReactionsByMessageIds(Collection<UUID> messageIds, UUID viewerId) {
        if (messageIds == null || messageIds.isEmpty()) return Map.of();
        List<MessageReaction> all = reactionsRepository.findByMessageIdIn(messageIds);
        Map<UUID, List<MessageReaction>> byMsg = new HashMap<>();
        for (MessageReaction r : all) {
            byMsg.computeIfAbsent(r.getMessage().getId(), _ -> new ArrayList<>()).add(r);
        }
        Map<UUID, List<ReactionDto>> result = new HashMap<>();
        for (Map.Entry<UUID, List<MessageReaction>> entry : byMsg.entrySet()) {
            result.put(entry.getKey(), groupReactions(entry.getValue(), viewerId));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public List<ReactionDto> getReactionsForMessage(UUID messageId, UUID viewerId) {
        return groupReactions(reactionsRepository.findByMessageId(messageId), viewerId);
    }

    private void insertReaction(Message message, User user, String emoji, String hash) {
        long userCount = reactionsRepository.countByMessage_IdAndUser_Id(message.getId(), user.getId());
        if (userCount >= MAX_REACTIONS_PER_USER_PER_MESSAGE) {
            throw new BadRequestException("Na jednu zprávu můžeš přidat nejvýše " + MAX_REACTIONS_PER_USER_PER_MESSAGE + " reakcí.");
        }
        long distinctCount = reactionsRepository.countDistinctEmojis(message.getId());
        if (distinctCount >= MAX_DISTINCT_EMOJIS_PER_MESSAGE) {
            throw new BadRequestException("Tato zpráva už má maximální počet různých reakcí.");
        }
        reactionsRepository.saveAndFlush(new MessageReaction(message, user, emoji, hash));
    }

    private Message validateMessageAccess(Chat chat, UUID messageId, User user) {
        Contact contact = contactService.getContactByHolderAndContactChatsContains(user, chat);
        if (!Utils.canInteract(contact)) {
            throw new BadRequestException("V tomto chatu nemůžeš reagovat na zprávy.");
        }
        Message message = messagesRepository.findMessageById(messageId)
                .orElseThrow(() -> new ResourceNotFoundException("Zpráva neexistuje."));
        if (!message.getChat().getId().equals(chat.getId())) {
            throw new UnauthorizedToOperateException("Zpráva nepatří do tohoto chatu.");
        }
        return message;
    }

    private void emitReactionEvent(UUID chatId, UUID messageId, UUID actorId, String emoji, String action) {
        // Viewer-neutral snapshot so every subscriber can compute reactedByMe locally.
        List<ReactionDto> neutral = groupReactions(reactionsRepository.findByMessageId(messageId), null);
        notificationService.notify(EventType.CHAT_MESSAGE_REACTION, Map.of(
                "chatId", chatId,
                "messageId", messageId,
                "userId", actorId,
                "emoji", emoji,
                "action", action,
                "reactions", neutral
        ));
    }

    private void notifyMessageAuthor(Message message, User actor, String emoji) {
        User author = message.getAuthor();
        if (author == null || author.getId().equals(actor.getId())) return;
        pushNotificationService.createAndDispatch(
                author,
                actor,
                NotificationType.REACTION,
                message.getChat().getId(),
                message.getId(),
                actor.getName() + " zareagoval(a) " + emoji,
                Utils.shorten(message.getText(), 120)
        );
    }

    private List<ReactionDto> groupReactions(List<MessageReaction> reactions, UUID viewerId) {
        if (reactions == null || reactions.isEmpty()) return List.of();
        Map<String, List<UUID>> grouped = new LinkedHashMap<>();
        for (MessageReaction r : reactions) {
            String emoji = r.getEmoji();
            if (emoji == null || emoji.isBlank()) continue;
            grouped.computeIfAbsent(emoji, _ -> new ArrayList<>()).add(r.getUser().getId());
        }
        return grouped.entrySet().stream()
                .map(e -> new ReactionDto(
                        e.getKey(),
                        e.getValue().size(),
                        viewerId != null && e.getValue().contains(viewerId),
                        List.copyOf(e.getValue())
                ))
                .sorted(Comparator.comparingInt(ReactionDto::count).reversed().thenComparing(ReactionDto::emoji))
                .toList();
    }

    public static String normalizeAndValidateEmoji(String rawEmoji) {
        if (rawEmoji == null) throw new BadRequestException("Chybí reakce.");
        String emoji = rawEmoji.trim();
        if (emoji.isEmpty() || emoji.length() > 32) {
            throw new BadRequestException("Neplatná reakce.");
        }
        if (emoji.codePoints().anyMatch(cp -> Character.isWhitespace(cp) || Character.isISOControl(cp))) {
            throw new BadRequestException("Reakce nesmí obsahovat mezery ani řídicí znaky.");
        }
        return emoji;
    }
}

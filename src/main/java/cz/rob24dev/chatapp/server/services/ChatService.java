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

import cz.rob24dev.chatapp.server.dto.ChatDto;
import cz.rob24dev.chatapp.server.dto.MessageDto;
import cz.rob24dev.chatapp.server.dto.requests.CreateChatRequest;
import cz.rob24dev.chatapp.server.dto.requests.EditChatRequest;
import cz.rob24dev.chatapp.server.dto.requests.SendOrEditMessageRequest;
import cz.rob24dev.chatapp.server.dto.responses.GetMessagesResponse;
import cz.rob24dev.chatapp.server.exceptions.BadRequestException;
import cz.rob24dev.chatapp.server.exceptions.ResourceNotFoundException;
import cz.rob24dev.chatapp.server.exceptions.UnauthorizedToOperateException;
import cz.rob24dev.chatapp.server.models.FileType;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.conversation.Chat;
import cz.rob24dev.chatapp.server.models.conversation.ChatReadState;
import cz.rob24dev.chatapp.server.models.conversation.Contact;
import cz.rob24dev.chatapp.server.models.conversation.Message;
import cz.rob24dev.chatapp.server.repositories.ChatReadStateRepository;
import cz.rob24dev.chatapp.server.repositories.ChatsRepository;
import cz.rob24dev.chatapp.server.utils.Utils;
import cz.rob24dev.chatapp.server.websocket.EventType;
import cz.rob24dev.chatapp.server.websocket.NotificationService;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class ChatService {


    private final UserService userService;
    private final ContactService contactService;
    private final ChatsRepository chatsRepository;
    private final MessagesService messagesService;
    private final NotificationService notificationService;
    private final FileService fileService;
    private final ChatReadStateRepository chatReadStateRepository;

    public ChatService(UserService userService, ContactService contactService, ChatsRepository chatsRepository, MessagesService messagesService, NotificationService notificationService, FileService fileService, ChatReadStateRepository chatReadStateRepository) {
        this.userService = userService;
        this.contactService = contactService;
        this.chatsRepository = chatsRepository;
        this.messagesService = messagesService;
        this.notificationService = notificationService;
        this.fileService = fileService;
        this.chatReadStateRepository = chatReadStateRepository;
    }


    @Transactional
    public boolean canWriteToChat(UUID userId, UUID chatId) {
        User user = userService.findActiveUser(userId).orElse(null);
        if (user == null) return false;
        Optional<Chat> chat = chatsRepository.findChatByActorsContainsAndId(user, chatId);
        return chat.map(value -> contactService.findContactByHolderAndChat(user, value).map(Utils::canInteract).orElse(false)).orElse(false);
    }


    @Transactional
    public void createNewChatWithContact(UUID requestorId, CreateChatRequest createChatRequest) {
        User requestor = userService.getUserById(requestorId);
        Contact contact = contactService.getContactById(createChatRequest.getContactId());
        if(!contact.getHolder().getId().equals(requestor.getId())) throw new UnauthorizedToOperateException("Nemáš povolení přidávat chat do tohohle kontaktu.");
        if(!Utils.canInteract(contact)) throw new BadRequestException("S tímto kontaktem nemůžeš tvořit nové chaty.");
        if(contact.getContactUser().isDeleted()) throw new BadRequestException("S tímto kontaktem nemůžeš tvořit nové chaty.");
        Chat chat = new Chat();
        chat.setName(createChatRequest.getName().trim());

        String chatIcon = Utils.normalizeIcon(createChatRequest.getIcon());
        if(fileService.checkImage(chatIcon, FileType.CHAT_ICON)) chat.setIconUrl(chatIcon);
        else throw new BadRequestException("Neplatná chat ikonka, zkuste to znovu.");

        chat.setActors(new ArrayList<>(List.of(requestor, contact.getContactUser())));
        chatsRepository.save(chat);
        createReadStates(chat);

        contact.getContactChats().add(chat);

        Contact reverseContact = contactService.getContactByHolderAndContactUser(contact.getContactUser(), requestor);

        reverseContact.getContactChats().add(chat);

        contactService.save(contact);
        contactService.save(reverseContact);
        notificationService.notify(EventType.CHAT_CREATE, Map.of("userId", reverseContact.getHolder().getId(), "chat", ChatDto.from(chat, reverseContact.getHolder(), 0)));
    }

    @Transactional
    public void editChat(@Valid EditChatRequest editChatRequest, UUID chatId, UUID requestorId) {
        User requestor = userService.getUserById(requestorId);
        Chat chat = getChatByActorsContainsAndId(requestorId, chatId);
        Contact contact = contactService.getContactByHolderAndContactChatsContains(requestor, chat);
        Contact reverseContact = contactService.getContactByHolderAndContactUser(contact.getContactUser(), requestor);
        if(chat.isGlobal()) throw new BadRequestException("Global chat nejde upravit.");
        if(!chat.getId().equals(chatId)) throw new UnauthorizedToOperateException("Nemáš povolení upravovat tento chat.");
        if(!Utils.canInteract(contact)) throw new BadRequestException("S tímto kontaktem nemůžeš upravovat chaty.");
        chat.setName(editChatRequest.getName().trim());
        String oldIcon = chat.getIconUrl();
        String chatIcon = Utils.normalizeIcon(editChatRequest.getIcon());
        if(fileService.checkImage(chatIcon, FileType.CHAT_ICON)) chat.setIconUrl(chatIcon);
        else throw new BadRequestException("Neplatná chat ikonka, zkuste to znovu.");
        if(!Objects.equals(oldIcon, chat.getIconUrl())) fileService.deleteIfUnusedAfterCommit(oldIcon);

        chatsRepository.save(chat);
        User reverseHolder = reverseContact.getHolder();
        notificationService.notify(EventType.CHAT_EDIT, Map.of("userId", reverseHolder.getId(), "chat", ChatDto.from(chat, reverseHolder, unreadCount(chat, reverseHolder))));
    }

    @Transactional
    public void deleteChat(UUID chatId, UUID requestorId) {
        User requestor = userService.getUserById(requestorId);
        Chat chat = getChatByActorsContainsAndId(requestorId, chatId);
        if(!getChatsActorsIds(chat).contains(requestorId)) throw new UnauthorizedToOperateException("Nemáš povolení mazat tento chat.");
        if(chat.isGlobal()) throw new BadRequestException("Global chat nejde odstranit.");
        Contact contact = contactService.getContactByHolderAndContactChatsContains(requestor, chat);
        if(!Utils.canInteract(contact)) throw new BadRequestException("S tímto kontaktem nemůžeš mazat chaty.");
        Contact reverseContact = contactService.getContactByHolderAndContactUser(contact.getContactUser(), requestor);
        contact.getContactChats().remove(chat);
        reverseContact.getContactChats().remove(chat);
        contactService.save(contact);
        contactService.save(reverseContact);

        chatsRepository.delete(chat);
        fileService.deleteIfUnusedAfterCommit(chat.getIconUrl());
        notificationService.notify(EventType.CHAT_REMOVE, Map.of("userId", reverseContact.getHolder().getId(), "chatId", chat.getId()));
    }

    @Transactional
    public void save(Chat chat) {
        chatsRepository.save(chat);
    }



    public Chat getChatByActorsContainsAndId(UUID requestorId, UUID chatId) {
        User user = userService.getUserById(requestorId);
        Optional<Chat> optionalChat = chatsRepository.findChatByActorsContainsAndId(user, chatId);
        if(optionalChat.isEmpty()) throw new ResourceNotFoundException("Chat nenalezen.");
        return optionalChat.get();
    }



    public List<UUID> getChatsActorsIds(Chat chat) {
        List<UUID> chatsActorsIds = new ArrayList<>();
        chat.getActors().forEach(actor -> chatsActorsIds.add(actor.getId()));
        return chatsActorsIds;
    }

    @Transactional
    public GetMessagesResponse getMessages(User requestor, UUID chatId, int limit, LocalDateTime before) {
        Chat chat = getChatByActorsContainsAndId(requestor.getId(), chatId);
        if(!getChatsActorsIds(chat).contains(requestor.getId())) throw new UnauthorizedToOperateException("Nemáš oprávnění nahlížet na tento chat.");
        List<Message> messages;
        limit++;
        Pageable messagesPageable = PageRequest.of(0, limit);
        limit--;
        if(before == null) messages = messagesService.getMessagesByChat(chat, messagesPageable);
        else messages = messagesService.getMessagesByChatAndCreatedAtBefore(chat, before, messagesPageable);
        boolean hasMore = messages.size() > limit;
        if(hasMore) messages = messages.subList(0, limit);
        Collections.reverse(messages);
        Set<UUID> replyIds = messages.stream()
                .map(Message::getReplyToId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<UUID, Message> originals = messagesService.getAllMessagesWithIds(replyIds).stream()
                .collect(Collectors.toMap(Message::getId, m -> m));

        List<MessageDto> messagesFinal = messages.stream()
                .map(m -> MessageDto.from(m, Utils.getReplyDtoForOriginals(m.getReplyToId(), originals)))
                .toList();
        return new GetMessagesResponse(messagesFinal, hasMore);
    }

    @Transactional
    public MessageDto sendMessage(UUID chatId, User author, @NotBlank String text, UUID replyToId) {
        Chat chat = getChatByActorsContainsAndId(author.getId(), chatId);
        if(!getChatsActorsIds(chat).contains(author.getId()))  throw new UnauthorizedToOperateException("Nemáš oprávnění posílat zprávy do tohohle chatu.");

        Contact contact = contactService.getContactByHolderAndContactChatsContains(author, chat);
        if(!Utils.canInteract(contact)) throw new BadRequestException("Tomuhle uživateli nemůžeš poslat zprávu.");
        Message replyMessage = null;
        if(replyToId != null) {
            replyMessage = messagesService.getMessageById(replyToId).orElseThrow(() -> new ResourceNotFoundException("Zpráva na kterou chceš odpovídat neexistuje"));
            if(!replyMessage.getChat().getId().equals(chatId)) throw new UnauthorizedToOperateException("Zpráva na kterou chceš odpovědět není v tomto chatu.");
        }
        Message message = new Message();
        message.setChat(chat);
        message.setText(text);
        message.setAuthor(author);
        message.setReplyToId(replyToId);
        message.setCreatedAt(LocalDateTime.now());
        messagesService.save(message);
        MessageDto messageDto = MessageDto.from(message, Utils.getReplyDtoForOriginal(replyToId, replyMessage));
        notificationService.notify(EventType.CHAT_MESSAGE_SEND, Map.of("userId", author.getId(), "chatId", chatId, "message", messageDto));
        return messageDto;
    }


    @Transactional
    public List<ChatDto> getUserChatsDto(UUID userId) {
        User user = userService.getUserById(userId);
        List<Chat> chats = chatsRepository.findChatsOfUserWithActors(user.getId());
        Map<UUID, Integer> unread = unreadCounts(user.getId(), chats.stream().map(Chat::getId).toList());
        return chats.stream()
                .map(chat -> ChatDto.from(chat, user, unread.getOrDefault(chat.getId(), 0)))
                .toList();
    }

    @Transactional
    public MessageDto editMessage(UUID messageChatId, UUID requestorId, Message message, SendOrEditMessageRequest sendOrEditMessageRequest) {
        Contact contact = contactService.getContactByHolderAndContactChatsContains(message.getAuthor(), message.getChat());
        Chat chat = getChatByActorsContainsAndId(requestorId, messageChatId);
        if(!getChatsActorsIds(chat).contains(requestorId)) throw new UnauthorizedToOperateException("Nemáš povolení upravovat zprávy v tomto chatu.");
        if(!message.getChat().getId().equals(chat.getId())) throw new UnauthorizedToOperateException("Tuto zprávu nelze upravit.");
        if(!message.getAuthor().getId().equals(requestorId)) throw new UnauthorizedToOperateException("Nemůžeš upravovat zprávu, která není tvoje.");
        if(!Utils.canInteract(contact)) throw new BadRequestException("V tomto chatu nemůžeš upravovat zprávu.");
        if(message.getText().equals(sendOrEditMessageRequest.getText())) throw new BadRequestException("Text zprávy se nezměnil.");
        message.setEdited(true);
        message.setText(sendOrEditMessageRequest.getText());
        messagesService.save(message);

        Message replyMessage = null;
        if(message.getReplyToId() != null) replyMessage = messagesService.getMessageById(message.getReplyToId()).orElse(null);

        MessageDto messageDto = MessageDto.from(message, Utils.getReplyDtoForOriginal(message.getReplyToId(), replyMessage));
        notificationService.notify(EventType.CHAT_MESSAGE_EDIT, Map.of("chatId", chat.getId(), "messageId", message.getId(), "text", sendOrEditMessageRequest.getText()));
        return messageDto;
    }

    @Transactional
    public void deleteMessage(UUID messageChatId, UUID requestorId, Message message) {
        Chat chat = getChatByActorsContainsAndId(requestorId, messageChatId);
        if(!getChatsActorsIds(chat).contains(requestorId)) throw new UnauthorizedToOperateException("Nemáš povolení odstranovat zprávy v tomto chatu.");
        if(!message.getChat().getId().equals(chat.getId())) throw new UnauthorizedToOperateException("Tuto zprávu nelze smazat.");
        if(!message.getAuthor().getId().equals(requestorId)) throw new UnauthorizedToOperateException("Nemůžeš smazat zprávu, která není tvoje.");
        Contact contact = contactService.getContactByHolderAndContactChatsContains(message.getAuthor(), message.getChat());
        if(!Utils.canInteract(contact)) throw new BadRequestException("V tomto chatu nemůžeš smazat zprávu.");
        messagesService.delete(message);
        notificationService.notify(EventType.CHAT_MESSAGE_DELETE, Map.of("chatId", chat.getId(), "messageId", message.getId()));
    }

    @Transactional
    public void makeChatAsRead(UUID chatId, UUID requestorId) {
        Chat chat = getChatByActorsContainsAndId(requestorId, chatId);
        if(!getChatsActorsIds(chat).contains(requestorId)) throw new UnauthorizedToOperateException("Nemáš povolení označovat tento chat.");
        LocalDateTime now = LocalDateTime.now();
        if(chatReadStateRepository.markRead(chatId, requestorId, now) == 0) {
            chatReadStateRepository.save(new ChatReadState(chat, userService.getUserById(requestorId), now));
        }
    }

    @Transactional
    public void createReadStates(Chat chat) {
        LocalDateTime now = LocalDateTime.now();
        for (User actor : chat.getActors()) {
            chatReadStateRepository.save(new ChatReadState(chat, actor, now));
        }
    }

    public Map<UUID, Integer> unreadCounts(UUID userId, Collection<UUID> chatIds) {
        if (chatIds.isEmpty()) return Map.of();
        Map<UUID, Integer> result = new HashMap<>();
        for (Object[] row : chatReadStateRepository.countUnread(userId, chatIds)) {
            result.put((UUID) row[0], ((Number) row[1]).intValue());
        }
        return result;
    }

    public int unreadCount(Chat chat, User user) {
        return unreadCounts(user.getId(), List.of(chat.getId())).getOrDefault(chat.getId(), 0);
    }
}

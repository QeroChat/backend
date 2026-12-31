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

import cz.rob24dev.chatapp.server.dto.AttachmentDto;
import cz.rob24dev.chatapp.server.dto.ChatDto;
import cz.rob24dev.chatapp.server.dto.MessageDto;
import cz.rob24dev.chatapp.server.dto.ReactionDto;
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
import cz.rob24dev.chatapp.server.models.conversation.MessageAttachment;
import cz.rob24dev.chatapp.server.models.conversation.MessageReaction;
import cz.rob24dev.chatapp.server.models.notifications.NotificationType;
import cz.rob24dev.chatapp.server.repositories.ChatReadStateRepository;
import cz.rob24dev.chatapp.server.repositories.ChatsRepository;
import cz.rob24dev.chatapp.server.repositories.MessageAttachmentsRepository;
import cz.rob24dev.chatapp.server.repositories.MessageReactionsRepository;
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
    private final MessageReactionsRepository messageReactionsRepository;
    private final MessageAttachmentsRepository messageAttachmentsRepository;
    private final PushNotificationService pushNotificationService;

    public ChatService(UserService userService,
                       ContactService contactService,
                       ChatsRepository chatsRepository,
                       MessagesService messagesService,
                       NotificationService notificationService,
                       FileService fileService,
                       ChatReadStateRepository chatReadStateRepository,
                       MessageReactionsRepository messageReactionsRepository,
                       MessageAttachmentsRepository messageAttachmentsRepository,
                       PushNotificationService pushNotificationService) {
        this.userService = userService;
        this.contactService = contactService;
        this.chatsRepository = chatsRepository;
        this.messagesService = messagesService;
        this.notificationService = notificationService;
        this.fileService = fileService;
        this.chatReadStateRepository = chatReadStateRepository;
        this.messageReactionsRepository = messageReactionsRepository;
        this.messageAttachmentsRepository = messageAttachmentsRepository;
        this.pushNotificationService = pushNotificationService;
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
        pushNotificationService.createAndDispatch(
                reverseContact.getHolder(),
                requestor,
                NotificationType.CHAT_CREATED,
                chat.getId(),
                null,
                requestor.getName() + " vytvořil(a) nový kanál",
                "#" + chat.getName()
        );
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

        List<String> attachmentObjects = messageAttachmentsRepository.findByChat_Id(chat.getId()).stream()
                .flatMap(a -> java.util.stream.Stream.of(a.getObjectName(), a.getThumbObjectName()))
                .filter(Objects::nonNull)
                .toList();
        chatsRepository.delete(chat);
        fileService.deleteIfUnusedAfterCommit(chat.getIconUrl());
        fileService.deleteAttachmentObjectsAfterCommit(attachmentObjects);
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

        List<UUID> msgIds = messages.stream().map(Message::getId).toList();
        Map<UUID, List<ReactionDto>> reactionsByMsg = new HashMap<>();
        Map<UUID, List<AttachmentDto>> attachmentsByMsg = new HashMap<>();
        if (!msgIds.isEmpty()) {
            Map<UUID, List<MessageReaction>> rawReactions = new HashMap<>();
            for (MessageReaction r : messageReactionsRepository.findByMessageIdIn(msgIds)) {
                rawReactions.computeIfAbsent(r.getMessage().getId(), _ -> new ArrayList<>()).add(r);
            }
            for (Map.Entry<UUID, List<MessageReaction>> entry : rawReactions.entrySet()) {
                reactionsByMsg.put(entry.getKey(), groupReactions(entry.getValue(), requestor.getId()));
            }
            for (MessageAttachment a : messageAttachmentsRepository.findByMessage_IdIn(msgIds)) {
                attachmentsByMsg.computeIfAbsent(a.getMessage().getId(), _ -> new ArrayList<>()).add(AttachmentDto.from(a));
            }
        }

        List<MessageDto> messagesFinal = messages.stream()
                .map(m -> MessageDto.from(
                        m,
                        Utils.getReplyDtoForOriginals(m.getReplyToId(), originals),
                        reactionsByMsg.getOrDefault(m.getId(), List.of()),
                        attachmentsByMsg.getOrDefault(m.getId(), List.of())
                ))
                .toList();
        return new GetMessagesResponse(messagesFinal, hasMore);
    }

    @Transactional
    public MessageDto sendMessage(UUID chatId, User author, String text, UUID replyToId) {
        return sendMessage(chatId, author, text, replyToId, null);
    }

    @Transactional
    public MessageDto sendMessage(UUID chatId, User author, String text, UUID replyToId, List<UUID> attachmentIds) {
        String cleanText = text == null ? "" : text.trim();
        List<UUID> cleanAttIds = attachmentIds == null ? List.of() : attachmentIds.stream().filter(Objects::nonNull).distinct().toList();
        if (cleanText.isEmpty() && cleanAttIds.isEmpty()) {
            throw new BadRequestException("Zpráva nesmí být prázdná.");
        }
        if (cleanAttIds.size() > 5) {
            throw new BadRequestException("K jedné zprávě můžeš přiložit nejvýše 5 souborů.");
        }
        Chat chat = getChatByActorsContainsAndId(author.getId(), chatId);
        if(!getChatsActorsIds(chat).contains(author.getId()))  throw new UnauthorizedToOperateException("Nemáš oprávnění posílat zprávy do tohohle chatu.");

        Contact contact = contactService.getContactByHolderAndContactChatsContains(author, chat);
        if(!Utils.canInteract(contact)) throw new BadRequestException("Tomuhle uživateli nemůžeš poslat zprávu.");
        Message replyMessage = null;
        if(replyToId != null) {
            replyMessage = messagesService.getMessageById(replyToId).orElseThrow(() -> new ResourceNotFoundException("Zpráva na kterou chceš odpovídat neexistuje"));
            if(!replyMessage.getChat().getId().equals(chatId)) throw new UnauthorizedToOperateException("Zpráva na kterou chceš odpovědět není v tomto chatu.");
        }

        List<MessageAttachment> pendingAttachments = List.of();
        if (!cleanAttIds.isEmpty()) {
            pendingAttachments = messageAttachmentsRepository.findByIdInAndChat_IdAndMessageIsNull(cleanAttIds, chatId);
            if (pendingAttachments.size() != cleanAttIds.size()) {
                throw new BadRequestException("Některá z příloh neexistuje nebo už byla použita.");
            }
            boolean allOwned = pendingAttachments.stream().allMatch(a -> a.getUploader().getId().equals(author.getId()));
            if (!allOwned) {
                throw new UnauthorizedToOperateException("Nemůžeš odeslat cizí přílohu.");
            }
        }

        Message message = new Message();
        message.setChat(chat);
        message.setText(cleanText);
        message.setAuthor(author);
        message.setReplyToId(replyToId);
        message.setCreatedAt(LocalDateTime.now());
        messagesService.save(message);

        List<AttachmentDto> attachmentDtos = new ArrayList<>();
        for (MessageAttachment a : pendingAttachments) {
            a.setMessage(message);
            messageAttachmentsRepository.save(a);
            attachmentDtos.add(AttachmentDto.from(a));
        }

        MessageDto messageDto = MessageDto.from(message, Utils.getReplyDtoForOriginal(replyToId, replyMessage), List.of(), attachmentDtos);
        notificationService.notify(EventType.CHAT_MESSAGE_SEND, Map.of("userId", author.getId(), "chatId", chatId, "message", messageDto));

        String preview = !cleanText.isEmpty()
                ? Utils.shorten(cleanText, 160)
                : (attachmentDtos.size() == 1 ? "Příloha: " + attachmentDtos.getFirst().fileName() : attachmentDtos.size() + " příloh");
        for (User actor : chat.getActors()) {
            if (!actor.getId().equals(author.getId())) {
                pushNotificationService.createAndDispatch(
                        actor,
                        author,
                        NotificationType.MESSAGE,
                        chatId,
                        message.getId(),
                        author.getName() + " · #" + chat.getName(),
                        preview
                );
            }
        }
        return messageDto;
    }

    @Transactional
    public AttachmentDto uploadAttachment(UUID chatId, UUID uploaderId, org.springframework.web.multipart.MultipartFile file) {
        User uploader = userService.getUserById(uploaderId);
        Chat chat = getChatByActorsContainsAndId(uploaderId, chatId);
        Contact contact = contactService.getContactByHolderAndContactChatsContains(uploader, chat);
        if (!Utils.canInteract(contact)) {
            throw new BadRequestException("V tomto chatu nemůžeš nahrávat soubory.");
        }
        FileService.UploadedAttachment uploaded = fileService.uploadEncryptedAttachment(file, uploaderId);
        MessageAttachment entity = new MessageAttachment();
        entity.setChat(chat);
        entity.setUploader(uploader);
        entity.setObjectName(uploaded.objectName());
        entity.setFileName(uploaded.fileName());
        entity.setContentType(uploaded.contentType());
        entity.setSizeBytes(uploaded.sizeBytes());
        entity.setEncrypted(true);
        entity.setRisky(uploaded.risky());
        entity.setWidth(uploaded.width());
        entity.setHeight(uploaded.height());
        entity.setThumbObjectName(uploaded.thumbObjectName());
        entity.setThumbContentType(uploaded.thumbContentType());
        messageAttachmentsRepository.save(entity);
        return AttachmentDto.from(entity);
    }

    @Transactional
    public DownloadedAttachment prepareAttachmentDownload(UUID chatId, UUID attachmentId, UUID requestorId, boolean thumb) {
        getChatByActorsContainsAndId(requestorId, chatId);
        MessageAttachment entity = messageAttachmentsRepository.findByIdAndChat_Id(attachmentId, chatId)
                .orElseThrow(() -> new ResourceNotFoundException("Příloha nebyla nalezena."));
        // Prevent other chat members from downloading unlinked draft uploads before they are sent.
        if (entity.getMessage() == null && !entity.getUploader().getId().equals(requestorId)) {
            throw new ResourceNotFoundException("Příloha nebyla nalezena.");
        }
        boolean useThumb = thumb && entity.getThumbObjectName() != null && !entity.getThumbObjectName().isBlank();
        String targetObject = useThumb ? entity.getThumbObjectName() : entity.getObjectName();
        String targetType = useThumb && entity.getThumbContentType() != null ? entity.getThumbContentType() : entity.getContentType();
        FileService.PreparedAttachment prepared = fileService.prepareAttachment(targetObject);
        return new DownloadedAttachment(entity.getFileName(), targetType, entity.isRisky(), useThumb, prepared);
    }

    public void streamAttachmentRange(FileService.PreparedAttachment prepared, long start, long end, java.io.OutputStream out) throws java.io.IOException {
        fileService.streamChunkedRange(prepared.objectName(), prepared.chunkedHeader(), start, end, out);
    }

    public record DownloadedAttachment(
            String fileName,
            String contentType,
            boolean risky,
            boolean thumbnail,
            FileService.PreparedAttachment prepared
    ) {}

    @Transactional
    public List<ChatDto> getUserChatsDto(UUID userId) {
        User user = userService.getUserById(userId);
        List<Chat> chats = chatsRepository.findChatsOfUserWithActors(user.getId());
        List<UUID> chatIds = chats.stream().map(Chat::getId).toList();
        Map<UUID, Integer> unread = unreadCounts(user.getId(), chatIds);
        Map<UUID, LocalDateTime> lastByChat = messagesService.getLastMessageAtByChatIds(chatIds);
        return chats.stream()
                .map(chat -> ChatDto.from(chat, user, unread.getOrDefault(chat.getId(), 0), lastByChat.get(chat.getId())))
                .sorted(Comparator
                        .comparing(ChatDto::lastMessageAt, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(Comparator.comparing(ChatDto::global).reversed())
                        .thenComparing(d -> d.name() == null ? "" : d.name().toLowerCase(Locale.ROOT)))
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
        if(sendOrEditMessageRequest.getText() == null || sendOrEditMessageRequest.getText().isBlank()) throw new BadRequestException("Text zprávy nesmí být prázdný.");
        if(message.getText().equals(sendOrEditMessageRequest.getText())) throw new BadRequestException("Text zprávy se nezměnil.");
        message.setEdited(true);
        message.setText(sendOrEditMessageRequest.getText());
        messagesService.save(message);

        Message replyMessage = null;
        if(message.getReplyToId() != null) replyMessage = messagesService.getMessageById(message.getReplyToId()).orElse(null);

        List<ReactionDto> reactions = groupReactions(messageReactionsRepository.findByMessageId(message.getId()), requestorId);
        List<AttachmentDto> attachments = messageAttachmentsRepository.findByMessage_Id(message.getId()).stream()
                .map(AttachmentDto::from)
                .toList();
        MessageDto messageDto = MessageDto.from(message, Utils.getReplyDtoForOriginal(message.getReplyToId(), replyMessage), reactions, attachments);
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
        List<String> attachmentObjects = messageAttachmentsRepository.findByMessage_Id(message.getId()).stream()
                .flatMap(a -> java.util.stream.Stream.of(a.getObjectName(), a.getThumbObjectName()))
                .filter(Objects::nonNull)
                .toList();
        messagesService.delete(message);
        fileService.deleteAttachmentObjectsAfterCommit(attachmentObjects);
        notificationService.notify(EventType.CHAT_MESSAGE_DELETE, Map.of("chatId", chat.getId(), "messageId", message.getId()));
    }

    private List<ReactionDto> groupReactions(List<MessageReaction> reactions, UUID viewerId) {
        if (reactions == null || reactions.isEmpty()) return List.of();
        Map<String, List<UUID>> grouped = new LinkedHashMap<>();
        for (MessageReaction r : reactions) {
            if (r.getEmoji() == null || r.getEmoji().isBlank()) continue;
            grouped.computeIfAbsent(r.getEmoji(), _ -> new ArrayList<>()).add(r.getUser().getId());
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

    @Transactional
    public void makeChatAsRead(UUID chatId, UUID requestorId) {
        Chat chat = getChatByActorsContainsAndId(requestorId, chatId);
        if(!getChatsActorsIds(chat).contains(requestorId)) throw new UnauthorizedToOperateException("Nemáš povolení označovat tento chat.");
        LocalDateTime now = LocalDateTime.now();
        if(chatReadStateRepository.markRead(chatId, requestorId, now) == 0) {
            chatReadStateRepository.save(new ChatReadState(chat, userService.getUserById(requestorId), now));
        }
        pushNotificationService.markReadByChat(requestorId, chatId);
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

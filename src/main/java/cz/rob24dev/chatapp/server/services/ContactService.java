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

import cz.rob24dev.chatapp.server.dto.ContactDto;
import cz.rob24dev.chatapp.server.exceptions.BadRequestException;
import cz.rob24dev.chatapp.server.exceptions.ConflictException;
import cz.rob24dev.chatapp.server.exceptions.ResourceNotFoundException;
import cz.rob24dev.chatapp.server.exceptions.UnauthorizedToOperateException;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.conversation.Chat;
import cz.rob24dev.chatapp.server.models.conversation.Contact;
import cz.rob24dev.chatapp.server.repositories.ContactRepository;
import cz.rob24dev.chatapp.server.repositories.MessagesRepository;
import cz.rob24dev.chatapp.server.websocket.EventType;
import cz.rob24dev.chatapp.server.websocket.NotificationService;
import jakarta.transaction.Transactional;
import jakarta.validation.constraints.NotBlank;
import org.springframework.stereotype.Service;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class ContactService {

    private final ContactRepository contactRepository;
    private final MessagesRepository messagesRepository;
    private final NotificationService notificationService;

    public ContactService(ContactRepository contactRepository, MessagesRepository messagesRepository, NotificationService notificationService) {
        this.contactRepository = contactRepository;
        this.messagesRepository = messagesRepository;
        this.notificationService = notificationService;
    }


    @Transactional
    public Chat createNewContactsAfterAcceptedFr(User sender, User receiver) {
        Contact senderContact = new Contact();
        senderContact.setHolder(sender);
        senderContact.setContactUser(receiver);
        Contact receiverContact = new Contact();
        receiverContact.setHolder(receiver);
        receiverContact.setContactUser(sender);

        Chat generalChat = new Chat();
        generalChat.setActors(new ArrayList<>(List.of(sender, receiver)));
        generalChat.setName("Obecný");
        generalChat.setGlobal(true);
        senderContact.getContactChats().add(generalChat);
        receiverContact.getContactChats().add(generalChat);

        contactRepository.save(senderContact);
        contactRepository.save(receiverContact);
        return generalChat;
    }

    public Contact getContactByHolderAndContactUser(User holder, User contactUser) {
        return contactRepository.findContactByHolderAndContactUser(holder, contactUser).orElseThrow(() -> new ResourceNotFoundException("Contact nenalezen."));
    }


    public Optional<Contact> getOptionalContactByHolderAndContactUser(User holder, User contactUser) {
        return contactRepository.findContactByHolderAndContactUser(holder, contactUser);
    }


    public Contact getContactById(@NotBlank UUID contactId) {
        return contactRepository.findContactById(contactId).orElseThrow(() -> new ResourceNotFoundException("Contact nenalezen."));
    }


    public Contact getContactByHolderAndContactChatsContains(User holder, Chat chat) {
        return contactRepository.findContactByHolderAndContactChatsContains(holder, chat).orElseThrow(() -> new ResourceNotFoundException("Contact nenalezen."));
    }


    public Optional<Contact> findContactByHolderAndChat(User holder, Chat chat) {
        return contactRepository.findContactByHolderAndContactChatsContains(holder, chat);
    }

    public void save(Contact contact) {
        contactRepository.save(contact);
    }


    @Transactional
    public List<ContactDto> getUserContactsDto(User user) {
        List<Contact> contacts = contactRepository.findContactsByHolderId(user.getId());
        Set<UUID> allChatIds = new HashSet<>();
        for (Contact c : contacts) {
            for (Chat ch : c.getContactChats()) {
                if (ch.getId() != null) allChatIds.add(ch.getId());
            }
        }
        Map<UUID, LocalDateTime> lastByChat = new HashMap<>();
        if (!allChatIds.isEmpty()) {
            for (Object[] row : messagesRepository.findLastMessageAtByChatIds(allChatIds)) {
                lastByChat.put((UUID) row[0], (LocalDateTime) row[1]);
            }
        }
        return contacts.stream()
                .map(c -> {
                    LocalDateTime latest = c.getContactChats().stream()
                            .map(ch -> lastByChat.get(ch.getId()))
                            .filter(Objects::nonNull)
                            .max(Comparator.naturalOrder())
                            .orElse(null);
                    return ContactDto.from(c, latest);
                })
                .sorted(Comparator
                        .comparing(ContactDto::lastMessageAt, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(d -> d.blocked() || d.blockedMe() || d.removed() || d.removedMe() || d.deleted())
                        .thenComparing(d -> d.name() == null ? "" : d.name().toLowerCase(Locale.ROOT)))
                .toList();
    }

    @Transactional
    public void blockContact(Contact blockContact, User requestor) {
        if(!blockContact.getHolder().getId().equals(requestor.getId())) throw new UnauthorizedToOperateException("Nemáš oprávnění manipulovat s tímto kontaktem.");
        Contact recieverContact = getContactByHolderAndContactUser(blockContact.getContactUser(), blockContact.getHolder());
        if(recieverContact.getId().equals(blockContact.getId())) throw new BadRequestException("Nemůžeš zablokovat sám sebe.");
        if(blockContact.getContactUser().isDeleted()) throw new BadRequestException("Smazaný účet nejde zablokovat.");
        if(recieverContact.isBlockedMe() && blockContact.isBlocked()) throw new ConflictException("Contact je již zablokován");
        recieverContact.setBlockedMe(true);
        blockContact.setBlocked(true);

        contactRepository.save(recieverContact);
        contactRepository.save(blockContact);
        notificationService.notify(EventType.USER_BLOCK, Map.of("userId", recieverContact.getHolder().getId(), "byId", requestor.getId()));
    }

    @Transactional
    public void unblockContact(Contact unblockContact, User requestor) {
        if(!unblockContact.getHolder().getId().equals(requestor.getId())) throw new UnauthorizedToOperateException("Nemáš oprávnění manipulovat s tímto kontaktem.");
        Contact recieverContact = getContactByHolderAndContactUser(unblockContact.getContactUser(), unblockContact.getHolder());
        if(recieverContact.getId().equals(unblockContact.getId())) throw new BadRequestException("Nemůžeš odblokovat sám sebe.");
        if(!recieverContact.isBlockedMe() && !unblockContact.isBlocked()) throw new ConflictException("Contact je již odblokován");
        recieverContact.setBlockedMe(false);
        unblockContact.setBlocked(false);

        contactRepository.save(recieverContact);
        contactRepository.save(unblockContact);
        notificationService.notify(EventType.USER_UNBLOCK, Map.of("userId", recieverContact.getHolder().getId(), "byId", requestor.getId()));
    }

    @Transactional
    public void removeContact(Contact removeContact, Contact recieverContact, User requestor) {
        if(!removeContact.getHolder().getId().equals(requestor.getId())) throw new UnauthorizedToOperateException("Nemáš oprávněndí manipulovat s tímto kontaktem.");
        if(recieverContact.getId().equals(removeContact.getId())) throw new BadRequestException("Nemůžeš odstranit sám sebe.");
        if(recieverContact.isRemovedMe() || removeContact.isRemovedMe()) throw new ConflictException("Už nejste přátelé.");
        recieverContact.setRemovedMe(true);
        removeContact.setRemoved(true);
        contactRepository.save(recieverContact);
        contactRepository.save(removeContact);
        notificationService.notify(EventType.REMOVE_FRIEND, Map.of("userId", recieverContact.getHolder().getId(), "byId", requestor.getId()));
    }

}

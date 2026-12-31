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

import cz.rob24dev.chatapp.server.dto.FriendRequestDto;
import cz.rob24dev.chatapp.server.exceptions.BadRequestException;
import cz.rob24dev.chatapp.server.exceptions.ConflictException;
import cz.rob24dev.chatapp.server.exceptions.ResourceNotFoundException;
import cz.rob24dev.chatapp.server.exceptions.UnauthorizedToOperateException;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.conversation.Chat;
import cz.rob24dev.chatapp.server.models.conversation.Contact;
import cz.rob24dev.chatapp.server.models.friends.FriendRequest;
import cz.rob24dev.chatapp.server.models.friends.FriendRequestState;
import cz.rob24dev.chatapp.server.models.notifications.NotificationType;
import cz.rob24dev.chatapp.server.repositories.FriendRequestsRepository;
import cz.rob24dev.chatapp.server.websocket.EventType;
import cz.rob24dev.chatapp.server.websocket.NotificationService;
import jakarta.transaction.Transactional;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class FriendRequestsService {

    private static final Duration DECLINED_COOLDOWN = Duration.ofHours(24);
    private final Map<String, Instant> declinedCooldowns = new ConcurrentHashMap<>();

    private final FriendRequestsRepository friendRequestsRepository;
    private final ChatService chatService;
    private final ContactService contactService;
    private final NotificationService notificationService;
    private final PushNotificationService pushNotificationService;

    public FriendRequestsService(FriendRequestsRepository friendRequestsRepository,
                                 ContactService contactService,
                                 ChatService chatService,
                                 NotificationService notificationService,
                                 PushNotificationService pushNotificationService) {
        this.friendRequestsRepository = friendRequestsRepository;
        this.contactService = contactService;
        this.chatService = chatService;
        this.notificationService = notificationService;
        this.pushNotificationService = pushNotificationService;
    }

    @Transactional
    public FriendRequestDto createNewRequestByContact(User sender, Contact contact) {
        if (contact == null || !contact.getHolder().getId().equals(sender.getId())) {
            throw new UnauthorizedToOperateException("Tento kontakt ti nepatří.");
        }
        User receiver = contact.getContactUser();
        if (receiver == null || receiver.isDeleted()) {
            throw new BadRequestException("Tomuto uživateli nelze poslat žádost o přátelství.");
        }
        if (contact.isBlocked() || contact.isBlockedMe()) {
            throw new UnauthorizedToOperateException("Tomuhle uživateli nemůžeš poslat žádost o přátelství.");
        }
        if (!contact.isRemoved() && !contact.isRemovedMe()) {
            throw new ConflictException("Už jste přátelé.");
        }
        if (isOnDeclinedCooldown(sender.getId(), receiver.getId())) {
            throw new ConflictException("Předchozí žádost byla odmítnuta. Zkus to později nebo použij kód přítele.");
        }
        return createNewRequest(sender, receiver);
    }

    public boolean isOnDeclinedCooldown(UUID senderId, UUID receiverId) {
        String key = cooldownKey(senderId, receiverId);
        Instant until = declinedCooldowns.get(key);
        if (until == null) return false;
        if (Instant.now().isAfter(until)) {
            declinedCooldowns.remove(key, until);
            return false;
        }
        return true;
    }

    private String cooldownKey(UUID senderId, UUID receiverId) {
        return senderId + "->" + receiverId;
    }

    @Transactional
    public FriendRequestDto createNewRequest(User sender, User receiver) {
        Optional<Contact> optionalContact = contactService.getOptionalContactByHolderAndContactUser(sender, receiver);
        Contact contact;
        if(sender.getId().equals(receiver.getId())) throw new ConflictException("Nemůžeš poslat friend request sám sobě.");
        if(optionalContact.isPresent()) {
            contact = optionalContact.get();
            if(!contact.isBlockedMe() && !contact.isBlocked() && !contact.isRemovedMe() && !contact.isRemoved()) throw new ConflictException("Už jste přátelé.");
            if(contact.isBlocked() || contact.isBlockedMe()) throw new UnauthorizedToOperateException("Tomuhle uživateli nemůžeš poslat žádost o přátelství.");
        }
        Optional<FriendRequest> existing = getFriendRequestBySenderAndReceiver(sender, receiver)
                .or(() -> getFriendRequestBySenderAndReceiver(receiver, sender));
        if(existing.isPresent()) {
            if(existing.get().getState() == FriendRequestState.PENDING)
                throw new ConflictException("Žádost o přátelství mezi vámi už čeká na vyřízení.");
            friendRequestsRepository.delete(existing.get());
            friendRequestsRepository.flush();
        }

        FriendRequest friendRequest = new FriendRequest();
        friendRequest.setReceiver(receiver);
        friendRequest.setSender(sender);
        friendRequest.setState(FriendRequestState.PENDING);
        friendRequestsRepository.save(friendRequest);
        FriendRequestDto friendRequestDto = FriendRequestDto.from(friendRequest, true);
        notificationService.notify(EventType.REQUEST_CREATE, Map.of("userId", receiver.getId(), "request", friendRequestDto));
        pushNotificationService.createAndDispatch(
                receiver,
                sender,
                NotificationType.FRIEND_REQUEST,
                null,
                null,
                "Nová žádost o přátelství",
                sender.getName() + " ti poslal(a) žádost o přátelství."
        );
        return FriendRequestDto.from(friendRequest, false);
    }

    @Transactional
    public void createFriendship(User first, User second) {
        Chat generalChat = contactService.createNewContactsAfterAcceptedFr(first, second);
        chatService.save(generalChat);
        chatService.createReadStates(generalChat);
    }

    @Transactional
    public void respondToFriendRequest(FriendRequest friendRequest, User requestor, boolean accepted) {
        if(friendRequestsRepository.findByReceiverAndId(requestor, friendRequest.getId()).isEmpty()) throw new UnauthorizedToOperateException("Nemáš oprávnění operovat s touto žádostí o přátelství.");
        if(friendRequest.getState() != FriendRequestState.PENDING) throw new ConflictException("Na tuto žádost již bylo zodpovězeno.");
        friendRequest.setState(accepted ? FriendRequestState.ACCEPTED : FriendRequestState.DECLINED);
        if(accepted) {
            Optional<Contact> contact = contactService.getOptionalContactByHolderAndContactUser(friendRequest.getSender(), friendRequest.getReceiver());
            Optional<Contact> reverseContact = contactService.getOptionalContactByHolderAndContactUser(friendRequest.getReceiver(), friendRequest.getSender());
            if(contact.isPresent() && reverseContact.isPresent()) {
                if(contact.get().isRemoved()) contact.get().setRemoved(false);
                if(contact.get().isRemovedMe()) contact.get().setRemovedMe(false);
                if(reverseContact.get().isRemoved()) reverseContact.get().setRemoved(false);
                if(reverseContact.get().isRemovedMe()) reverseContact.get().setRemovedMe(false);
            } else createFriendship(friendRequest.getSender(), friendRequest.getReceiver());
        }
        if(accepted) {
            declinedCooldowns.remove(cooldownKey(friendRequest.getSender().getId(), friendRequest.getReceiver().getId()));
            friendRequestsRepository.save(friendRequest);
        } else {
            declinedCooldowns.put(
                    cooldownKey(friendRequest.getSender().getId(), friendRequest.getReceiver().getId()),
                    Instant.now().plus(DECLINED_COOLDOWN)
            );
            friendRequestsRepository.delete(friendRequest);
        }
        notificationService.notify(EventType.REQUEST_RESPONSE, Map.of("userId", friendRequest.getSender().getId(),
                "request", FriendRequestDto.from(friendRequest, true),
                "accepted", accepted));
        if (accepted) {
            pushNotificationService.createAndDispatch(
                    friendRequest.getSender(),
                    requestor,
                    NotificationType.FRIEND_ACCEPTED,
                    null,
                    null,
                    "Žádost přijata",
                    requestor.getName() + " přijal(a) tvou žádost o přátelství."
            );
        }
    }

    public void deleteRequestAfterRemoveContact(User sender, Contact recieverContact) {
        Optional<FriendRequest> friendRequest = getFriendRequestBySenderAndReceiver(sender, recieverContact.getHolder());
        if(friendRequest.isEmpty()) friendRequest = getFriendRequestBySenderAndReceiver(recieverContact.getHolder(), sender);
        friendRequest.ifPresent(request -> deleteRequest(request, sender));
    }

    public void deleteRequest(FriendRequest friendRequest, User requestor) {
        if(friendRequestsRepository.findBySenderAndId(requestor, friendRequest.getId()).isEmpty()
                && friendRequestsRepository.findByReceiverAndId(requestor, friendRequest.getId()).isEmpty()) throw new UnauthorizedToOperateException("Nemáš oprávnění operovat s touto žádostí o přátelství.");
        friendRequestsRepository.delete(friendRequest);
    }



    public Optional<FriendRequest> getFriendRequestBySenderAndReceiver(User sender, User receiver) {
        return friendRequestsRepository.findBySenderAndReceiver(sender, receiver);
    }

    public FriendRequest getFriendRequestById(Long requestId) {
        return friendRequestsRepository.findFriendRequestById(requestId).orElseThrow(() -> new ResourceNotFoundException("Tato žádost o přátelství neexistuje."));
    }

    @Transactional
    public List<FriendRequestDto> getUserIncomingFriendsRequests(User user) {
        return friendRequestsRepository.findByReceiverIdAndState(user.getId(), FriendRequestState.PENDING).stream()
                .map(fr -> FriendRequestDto.from(fr, true))
                .toList();
    }

    @Transactional
    public List<FriendRequestDto> getUserOutgoingFriendsRequests(User user) {
        return friendRequestsRepository.findBySenderIdAndState(user.getId(), FriendRequestState.PENDING).stream()
                .map(fr -> FriendRequestDto.from(fr, false))
                .toList();
    }

}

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

import cz.rob24dev.chatapp.server.exceptions.ResourceNotFoundException;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.UserStates;
import cz.rob24dev.chatapp.server.models.logs.LogType;
import cz.rob24dev.chatapp.server.repositories.*;
import cz.rob24dev.chatapp.server.services.tokens.SessionsService;
import cz.rob24dev.chatapp.server.websocket.EventType;
import cz.rob24dev.chatapp.server.websocket.NotificationService;
import cz.rob24dev.chatapp.server.websocket.PresenceAudienceService;
import cz.rob24dev.chatapp.server.websocket.PresenceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AccountDeletionService {

    private final UserRepository userRepository;
    private final FriendRequestsRepository friendRequestsRepository;
    private final ActionTokensRepository actionTokensRepository;
    private final BetaSignUpRepository betaSignUpRepository;
    private final AuditLogsService auditLogsService;
    private final NotificationService notificationService;
    private final PresenceAudienceService presenceAudienceService;
    private final PresenceService presenceService;
    private final FileService fileService;
    private final SessionsService sessionsService;
    private final PushNotificationService pushNotificationService;

    public AccountDeletionService(UserRepository userRepository,
                                  FriendRequestsRepository friendRequestsRepository, ActionTokensRepository actionTokensRepository,
                                  BetaSignUpRepository betaSignUpRepository, AuditLogsService auditLogsService,
                                  NotificationService notificationService, PresenceAudienceService presenceAudienceService,
                                  PresenceService presenceService, FileService fileService,
                                  SessionsService sessionsService, PushNotificationService pushNotificationService) {
        this.pushNotificationService = pushNotificationService;
        this.sessionsService = sessionsService;
        this.fileService = fileService;
        this.userRepository = userRepository;
        this.friendRequestsRepository = friendRequestsRepository;
        this.actionTokensRepository = actionTokensRepository;
        this.betaSignUpRepository = betaSignUpRepository;
        this.auditLogsService = auditLogsService;
        this.notificationService = notificationService;
        this.presenceAudienceService = presenceAudienceService;
        this.presenceService = presenceService;
    }

    @Transactional
    public void deleteAccount(UUID userId) {
        User user = userRepository.findUserById(userId)
                .filter(u -> !u.isDeleted())
                .orElseThrow(() -> new ResourceNotFoundException("Uživatel nebyl nalezen."));

        List<UUID> audience = presenceAudienceService.allContactsOf(userId);

        friendRequestsRepository.deleteAllInvolving(user);
        actionTokensRepository.deleteAllOfRequestor(user);
        betaSignUpRepository.deleteByBetaUser(user);

        auditLogsService.log(LogType.DELETE_ACCOUNT, userId, null);
        sessionsService.revokeAll(userId);
        pushNotificationService.purgeUserData(userId);

        fileService.deleteIfUnusedAfterCommit(user.getAvatarUrl(), user.getBannerUrl());

        user.setDeleted(true);
        user.setFriendCode(null);
        user.setName("Smazaný uživatel");
        user.setEmail("deleted-" + UUID.randomUUID() + "@invalid");
        user.setPasswordHash(null);
        user.setAvatarUrl(null);
        user.setBannerUrl(null);
        user.setStateText(null);
        user.setFinalState(UserStates.UserState.OFFLINE);
        user.setUserSelectedState(null);
        user.getUserBadges().clear();
        user.setSendNewsLetter(false);
        user.invalidateTokens();
        userRepository.save(user);

        presenceService.disconnectAll(userId, true);
        notificationService.notify(EventType.UPDATE_PROFILE, Map.of("userId", userId, "audience", audience));
    }
}

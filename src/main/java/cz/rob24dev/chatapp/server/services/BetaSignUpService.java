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
import cz.rob24dev.chatapp.server.config.WebConfig;
import cz.rob24dev.chatapp.server.exceptions.BadRequestException;
import cz.rob24dev.chatapp.server.exceptions.ConflictException;
import cz.rob24dev.chatapp.server.models.BetaSignUp;
import cz.rob24dev.chatapp.server.models.EmailType;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.logs.LogType;
import cz.rob24dev.chatapp.server.repositories.BadgeRepository;
import cz.rob24dev.chatapp.server.repositories.BetaSignUpRepository;
import cz.rob24dev.chatapp.server.services.tokens.ActionTokensService;
import cz.rob24dev.chatapp.server.utils.Utils;
import cz.rob24dev.chatapp.server.websocket.EventType;
import cz.rob24dev.chatapp.server.websocket.NotificationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;

@Service
@Slf4j
public class BetaSignUpService {


    private final BetaSignUpRepository betaSignUpRepository;
    private final ActionTokensService actionTokensService;
    private final EmailSenderService emailSenderService;
    private final UserService userService;
    private final AuditLogsService auditLogsService;
    private final WebConfig webConfig;
    private final TransactionTemplate transactionTemplate;
    @Value("${qero.beta.invites-per-run:0}")
    private int invitesPerRun;
    @Value("${qero.beta.invite-all-on-startup:false}")
    private boolean inviteAllOnStartup;
    @Value("${qero.beta.invite-expiry-days:7}")
    private long inviteExpiryDays;
    @Value("${qero.beta.welcome-user-email:}")
    private String welcomeUserEmail;
    private final FriendRequestsService friendRequestsService;
    private final NotificationService notificationService;
    private final BadgeRepository badgeRepository;
    private final DataEncryption dataEncryption;
    @Value("${qero.beta.early-supporter.badge-id:1}")
    private long earlySupporterBadgeId;
    @Value("${qero.beta.early-supporter.until:2026-11-28T18:00:00+01:00}")
    private OffsetDateTime earlySupporterUntil;

    public BetaSignUpService(BetaSignUpRepository betaSignUpRepository, ActionTokensService actionTokensService,
                             EmailSenderService emailSenderService, UserService userService,
                             AuditLogsService auditLogsService, WebConfig webConfig,
                             PlatformTransactionManager transactionManager,
                             FriendRequestsService friendRequestsService, NotificationService notificationService,
                             BadgeRepository badgeRepository, DataEncryption dataEncryption) {
        this.dataEncryption = dataEncryption;
        this.badgeRepository = badgeRepository;
        this.friendRequestsService = friendRequestsService;
        this.notificationService = notificationService;
        this.betaSignUpRepository = betaSignUpRepository;
        this.actionTokensService = actionTokensService;
        this.emailSenderService = emailSenderService;
        this.userService = userService;
        this.auditLogsService = auditLogsService;
        this.webConfig = webConfig;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public Optional<BetaSignUp> getSignUpByEmail(String email) {
        String normalized = Utils.normalizeEmail(email);
        if (normalized == null || normalized.isBlank()) return Optional.empty();
        String hash = dataEncryption.blindIndex("beta-email", normalized);
        return betaSignUpRepository.findByEmailHash(hash)
                .or(() -> betaSignUpRepository.findByEmail(normalized));
    }

    public void saveBetaSignUp(BetaSignUp betaSignUp) {
        betaSignUpRepository.save(betaSignUp);
    }

    @Scheduled(cron = "${qero.beta.invite-cron:-}", zone = "Europe/Prague")
    public void sendScheduledInvites() {
        if (invitesPerRun <= 0) return;
        int sent = sendInviteBatch(invitesPerRun);
        log.info("Beta invitations: {} sent out of a maximum of {}", sent, invitesPerRun);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void inviteAllWaitingOnStartup() {
        if (!inviteAllOnStartup) return;
        int sent = sendInviteBatch(Integer.MAX_VALUE);
        log.info("Beta invitations on startup: {} sent to everyone waiting", sent);
    }

    public int sendInviteBatch(int limit) {
        List<BetaSignUp> batch = betaSignUpRepository
                .findByBetaUserIsNullAndInvitedAtIsNullOrderBySignedUpAtAsc(PageRequest.of(0, limit));
        int sent = 0;
        for (BetaSignUp signUp : batch) {
            UUID signUpId = signUp.getId();
            try {
                Boolean ok = transactionTemplate.execute(_ -> inviteOne(signUpId));
                if (Boolean.TRUE.equals(ok)) sent++;
            } catch (Exception e) {
                log.error("The invitation to apply for {} could not be sent: {}", signUpId, e.getMessage());
            }
        }
        return sent;
    }

    private boolean inviteOne(UUID signUpId) {
        BetaSignUp signUp = betaSignUpRepository.findById(signUpId).orElse(null);
        if (signUp == null || signUp.getBetaUser() != null || signUp.getInvitedAt() != null) return false;

        User existing = userService.getUserByEmail(signUp.getEmail());
        if (existing != null) {
            signUp.setBetaUser(existing);
            betaSignUpRepository.save(signUp);
            return false;
        }

        String token = actionTokensService.createBetaInviteToken(signUp, Duration.ofDays(inviteExpiryDays));
        signUp.setInvitedAt(LocalDateTime.now());
        betaSignUpRepository.save(signUp);

        emailSenderService.sendEmail(signUp.getEmail(), EmailType.BETA_INVITE, Map.of("expiry", inviteExpiryDays, "token", token));
        return true;
    }

    @Transactional
    public User acceptInvite(String token, String name, String password) {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.length() < 3 || cleanName.length() > 20)
            throw new BadRequestException("Jméno musí mít 3 až 20 znaků.");

        BetaSignUp signUp = actionTokensService.consumeBetaInviteToken(token);
        if (signUp.getBetaUser() != null)
            throw new ConflictException("Pozvánka už byla použita. Přihlas se e-mailem a heslem.");

        String email = signUp.getEmail().trim().toLowerCase(Locale.ROOT);
        if (userService.isEmailTaken(email))
            throw new ConflictException("Účet s tímto e-mailem už existuje. Přihlas se, nebo si obnov heslo.");

        return createUser(cleanName, email, password, signUp.isAgreeNews(), signUp, "beta_invite");
    }

    @Transactional
    public User register(String name, String email, String password, boolean agreeNews) {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.length() < 3 || cleanName.length() > 20)
            throw new BadRequestException("Jméno musí mít 3 až 20 znaků.");

        String cleanEmail = Utils.normalizeEmail(email);
        if (userService.isEmailTaken(cleanEmail))
            throw new ConflictException("Účet s tímto e-mailem už existuje. Přihlas se, nebo si obnov heslo.");

        BetaSignUp signUp = getSignUpByEmail(cleanEmail).orElse(null);
        boolean news = agreeNews || (signUp != null && signUp.isAgreeNews());
        return createUser(cleanName, cleanEmail, password, news, signUp, signUp == null ? "register" : "register_from_waitlist");
    }

    private User createUser(String name, String email, String password, boolean agreeNews, BetaSignUp signUp, String source) {
        User user = new User();
        user.setName(name);
        user.setEmail(email);
        user.setPasswordHash(webConfig.passwordEncoder().encode(password));
        user.setSendNewsLetter(agreeNews);
        userService.assignNewFriendCode(user);
        user = userService.save(user);

        if (signUp != null) {
            signUp.setBetaUser(user);
            betaSignUpRepository.save(signUp);
        }

        auditLogsService.log(
                LogType.REGISTER,
                user.getId(),
                Map.of("source", source)
        );
        addWelcomeFriend(user);
        return user;
    }

    private void addWelcomeFriend(User newUser) {
        if (welcomeUserEmail == null || welcomeUserEmail.isBlank()) return;
        User author = userService.getUserByEmail(welcomeUserEmail);
        if (author == null) {
            log.warn("Welcome friend: account from qero.beta.welcome-user-email does not exist, skipping");
            return;
        }
        if (author.getId().equals(newUser.getId())) return;
        friendRequestsService.createFriendship(author, newUser);
        notificationService.notify(EventType.FRIEND_ADDED, Map.of("userId", author.getId(), "friendName", newUser.getName()));
    }
}
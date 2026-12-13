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

import cz.rob24dev.chatapp.server.config.WebConfig;
import cz.rob24dev.chatapp.server.dto.SessionDto;
import cz.rob24dev.chatapp.server.dto.UserDto;
import cz.rob24dev.chatapp.server.dto.requests.ChangeEmailRequest;
import cz.rob24dev.chatapp.server.dto.requests.ChangePasswordRequest;
import cz.rob24dev.chatapp.server.dto.requests.ConfirmEmailRequest;
import cz.rob24dev.chatapp.server.dto.requests.UpdateProfileRequest;
import cz.rob24dev.chatapp.server.exceptions.*;
import cz.rob24dev.chatapp.server.models.FileType;
import cz.rob24dev.chatapp.server.models.Session;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.UserStates;
import cz.rob24dev.chatapp.server.models.conversation.Contact;
import cz.rob24dev.chatapp.server.models.logs.LogType;
import cz.rob24dev.chatapp.server.models.tokens.TokenType;
import cz.rob24dev.chatapp.server.services.*;
import cz.rob24dev.chatapp.server.services.tokens.ActionTokensService;
import cz.rob24dev.chatapp.server.services.tokens.AuthorizationService;
import cz.rob24dev.chatapp.server.services.tokens.SessionsService;
import cz.rob24dev.chatapp.server.utils.FriendCodes;
import cz.rob24dev.chatapp.server.utils.Utils;
import cz.rob24dev.chatapp.server.websocket.EventType;
import cz.rob24dev.chatapp.server.websocket.NotificationService;
import cz.rob24dev.chatapp.server.websocket.PresenceService;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@RestController
@RequestMapping("/v1/users")
public class UserController {

    private final WebConfig webConfig;
    private final UserService userService;
    private final AuditLogsService auditLogsService;
    private final ActionTokensService actionTokensService;
    private final ContactService contactService;
    private final FileService fileService;
    private final NotificationService notificationService;
    private final PresenceService presenceService;
    private final AccountDeletionService accountDeletionService;
    private final AuthorizationService authorizationService;
    private final SessionsService sessionsService;

    public UserController(WebConfig webConfig, UserService userService, AuditLogsService auditLogsService,
                          ActionTokensService actionTokensService, ContactService contactService,
                          FileService fileService, NotificationService notificationService,
                          PresenceService presenceService, AccountDeletionService accountDeletionService,
                          AuthorizationService authorizationService, SessionsService sessionsService) {
        this.webConfig = webConfig;
        this.userService = userService;
        this.auditLogsService = auditLogsService;
        this.actionTokensService = actionTokensService;
        this.contactService = contactService;
        this.fileService = fileService;
        this.notificationService = notificationService;
        this.presenceService = presenceService;
        this.accountDeletionService = accountDeletionService;
        this.authorizationService = authorizationService;
        this.sessionsService = sessionsService;
    }

    @GetMapping("/me")
    public ResponseEntity<?> getProfile(@RequestAttribute("authenticatedUserId") UUID userId) {
        User user = userService.getUserById(userId);
        return ResponseEntity.ok(Map.of("user", UserDto.forSelf(user)));
    }

    @PatchMapping("/me")
    public ResponseEntity<?> updateProfile(@Valid @RequestBody UpdateProfileRequest updateProfileRequest, @RequestAttribute("authenticatedUserId") UUID userId) {
        User user = userService.getUserById(userId);
        UserStates.UserState state = UserStates.findStateByString(updateProfileRequest.getStatus());
        if(state == null) throw new BadRequestException("Neplatný status.");
        user.setUserSelectedState(state);
        String oldAvatarUrl = user.getAvatarUrl();
        String oldBannerUrl = user.getBannerUrl();

        if(updateProfileRequest.getBannerUrl() != null && !updateProfileRequest.getBannerUrl().isEmpty()) {
            if(fileService.checkImage(updateProfileRequest.getBannerUrl(), FileType.BANNER)) user.setBannerUrl(updateProfileRequest.getBannerUrl());
            else throw new BadRequestException("Neplatný banner, zkuste ho nahrát znovu.");
        }

        if(updateProfileRequest.getAvatarUrl() != null && !updateProfileRequest.getAvatarUrl().isEmpty()) {
            if(fileService.checkImage(updateProfileRequest.getAvatarUrl(), FileType.PROFILE_PICTURE)) user.setAvatarUrl(updateProfileRequest.getAvatarUrl());
            else throw new BadRequestException("Neplatná profilovka, zkuste ji nahrát znovu.");
        }

        if(updateProfileRequest.getStatusText() != null) {
            String statusText = updateProfileRequest.getStatusText().trim();
            user.setStateText(statusText.isEmpty() ? null : statusText);
        }
        String name = updateProfileRequest.getName().trim();
        if(name.length() < 3) throw new BadRequestException("Jméno musí mít 3 až 20 znaků.");
        if(!name.equals(user.getName())) user.setName(name);

        userService.save(user);
        if(!Objects.equals(oldAvatarUrl, user.getAvatarUrl())) fileService.deleteIfUnusedAfterCommit(oldAvatarUrl);
        if(!Objects.equals(oldBannerUrl, user.getBannerUrl())) fileService.deleteIfUnusedAfterCommit(oldBannerUrl);
        if(!presenceService.refresh(userId)) notificationService.notify(EventType.UPDATE_PROFILE, Map.of("userId", userId));
        return ResponseEntity.ok(Map.of("user", UserDto.forSelf(user)));
    }

    @PostMapping("/me/friend-code")
    public ResponseEntity<?> regenerateFriendCode(@RequestAttribute("authenticatedUserId") UUID userId) {
        String code = userService.regenerateFriendCode(userId);
        return ResponseEntity.ok(Map.of("friendCode", FriendCodes.format(code)));
    }

    @DeleteMapping("/me/{kind:avatar|banner}")
    public ResponseEntity<?> removeImage(@PathVariable String kind, @RequestAttribute("authenticatedUserId") UUID userId) {
        User user = userService.getUserById(userId);
        boolean avatar = kind.equals("avatar");
        String oldUrl = avatar ? user.getAvatarUrl() : user.getBannerUrl();
        if(avatar) user.setAvatarUrl(null);
        else user.setBannerUrl(null);
        userService.save(user);
        fileService.deleteIfUnusedAfterCommit(oldUrl);
        notificationService.notify(EventType.UPDATE_PROFILE, Map.of("userId", userId));
        return ResponseEntity.ok(Map.of("user", UserDto.forSelf(user)));
    }

    @DeleteMapping("/me")
    public ResponseEntity<?> deleteProfile(@RequestAttribute("authenticatedUserId") UUID userId) {
        accountDeletionService.deleteAccount(userId);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/{id}/block")
    public ResponseEntity<?> blockUser(@PathVariable("id") UUID contactId, @RequestAttribute("authenticatedUserId") UUID userId) {
        User user = userService.getUserById(userId);
        Contact contact = contactService.getContactById(contactId);
        contactService.blockContact(contact, user);
        return ResponseEntity.ok(Map.of("message", "Blocknutí proběhlo úspěšně."));
    }
    @PostMapping("/{id}/unblock")
    public ResponseEntity<?> unblockUser(@PathVariable("id") UUID contactId, @RequestAttribute("authenticatedUserId") UUID userId) {
        User user = userService.getUserById(userId);
        Contact contact = contactService.getContactById(contactId);
        contactService.unblockContact(contact, user);
        return ResponseEntity.ok(Map.of("message", "Odblokování proběhlo úspěšně."));
    }


    @Transactional
    @PostMapping("/me/change-password")
    public ResponseEntity<?> changePassword(@Valid @RequestBody ChangePasswordRequest req,
                                            @RequestAttribute("authenticatedUserId") UUID userId,
                                            @RequestAttribute("authenticatedSessionId") UUID sessionId) {
        User user = userService.getUserById(userId);
        if(!webConfig.passwordEncoder().matches(req.getOldPassword(), user.getPasswordHash())) throw new BadRequestException("Staré heslo není správné.");
        if(webConfig.passwordEncoder().matches(req.getNewPassword(), user.getPasswordHash())) throw new ConflictException("Staré heslo je stejné jako nové.");

        user.setNewPassword(req.getNewPassword(), auditLogsService, webConfig);
        userService.save(user);
        sessionsService.revokeAllExcept(userId, sessionId);
        presenceService.disconnectAll(userId, false);

        Session session = sessionsService.findActive(sessionId, userId)
                .orElseThrow(() -> new UnauthorizedToOperateException("Přihlášení vypršelo."));
        return ResponseEntity.ok(Map.of("message", "Změna hesla proběhla úspěšně.",
                "token", authorizationService.generateToken(session)));
    }

    @PostMapping("/me/change-email")
    public ResponseEntity<?> changeEmail(@Valid @RequestBody ChangeEmailRequest changeEmailRequest, @RequestAttribute("authenticatedUserId") UUID userId) {
        User user = userService.getUserById(userId);
        String newEmail = Utils.normalizeEmail(changeEmailRequest.getNewEmail());
        if(!webConfig.passwordEncoder().matches(changeEmailRequest.getPassword(), user.getPasswordHash())) throw new BadCredentialsException("Heslo není správně.");
        if(userService.isEmailTaken(newEmail)) throw new ConflictException("E-mail je již zaregistrovaný!");
        actionTokensService.actionRequest(user, TokenType.VERIFY_EMAIL, Map.of("newData", newEmail));

        return ResponseEntity.ok(Map.of("message", "Na nový email byla zaslána žádost o ověření."));
    }

    @PostMapping("/me/confirm-email")
    public ResponseEntity<?> confirmEmail(@Valid @RequestBody ConfirmEmailRequest confirmEmailRequest) {
        actionTokensService.useToken(confirmEmailRequest.getToken(), TokenType.VERIFY_EMAIL, null);
        return ResponseEntity.ok(Map.of("message", "Změna emailu proběhla úspěšně."));
    }


    @GetMapping("/me/sessions")
    public ResponseEntity<?> getSessions(@RequestAttribute("authenticatedUserId") UUID userId,
                                         @RequestAttribute("authenticatedSessionId") UUID sessionId) {
        return ResponseEntity.ok(sessionsService.listActive(userId).stream().map(s -> SessionDto.from(s, sessionId)).toList());
    }

    @DeleteMapping("/me/sessions/{id}")
    public ResponseEntity<?> revokeSession(@PathVariable UUID id, @RequestAttribute("authenticatedUserId") UUID userId) {
        if (!sessionsService.revoke(id, userId)) throw new ResourceNotFoundException("Zařízení nebylo nalezeno.");
        auditLogsService.log(LogType.SESSION_REVOKE, userId, Map.of("sessionId", id.toString()));
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/me/sessions")
    public ResponseEntity<?> revokeOtherSessions(@RequestAttribute("authenticatedUserId") UUID userId,
                                                 @RequestAttribute("authenticatedSessionId") UUID sessionId) {
        int count = sessionsService.revokeAllExcept(userId, sessionId);
        auditLogsService.log(LogType.SESSION_REVOKE, userId, Map.of("count", count));
        return ResponseEntity.noContent().build();
    }
}

/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.services.tokens;

import cz.rob24dev.chatapp.server.config.WebConfig;
import cz.rob24dev.chatapp.server.exceptions.BadRequestException;
import cz.rob24dev.chatapp.server.exceptions.ConflictException;
import cz.rob24dev.chatapp.server.exceptions.SerializationFailedException;
import cz.rob24dev.chatapp.server.models.BetaSignUp;
import cz.rob24dev.chatapp.server.models.EmailType;
import cz.rob24dev.chatapp.server.models.tokens.ActionToken;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.logs.LogType;
import cz.rob24dev.chatapp.server.models.tokens.TokenType;
import cz.rob24dev.chatapp.server.repositories.ActionTokensRepository;
import cz.rob24dev.chatapp.server.services.AuditLogsService;
import cz.rob24dev.chatapp.server.services.EmailSenderService;
import cz.rob24dev.chatapp.server.services.UserService;
import cz.rob24dev.chatapp.server.websocket.PresenceService;
import jakarta.transaction.Transactional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

@Service
@Slf4j
public class ActionTokensService {

    private final ActionTokensRepository actionTokensRepository;
    private final SecureRandom secureRandom = new SecureRandom();
    private final EmailSenderService emailSenderService;
    private final WebConfig webConfig;
    private final AuditLogsService auditLogsService;
    private final UserService userService;
    private final ObjectMapper objectMapper;
    private final PresenceService presenceService;

    public ActionTokensService(EmailSenderService emailSenderService, ActionTokensRepository actionTokensRepository, WebConfig webConfig, AuditLogsService auditLogsService, UserService userService, ObjectMapper objectMapper, PresenceService presenceService) {
        this.presenceService = presenceService;
        this.emailSenderService = emailSenderService;
        this.actionTokensRepository = actionTokensRepository;
        this.webConfig = webConfig;
        this.auditLogsService = auditLogsService;
        this.userService = userService;
        this.objectMapper = objectMapper;
    }

    public String getMetadataJsonFromMap(Map<String, Object> metadataMap) {
        String jsonMetadata = null;

        if (metadataMap != null && !metadataMap.isEmpty()) {
            try {
                jsonMetadata = objectMapper.writeValueAsString(metadataMap);
            } catch (Exception e) {
                log.error("Failed to serialize action token metadata");
                jsonMetadata = "{\"error\": \"Serialization failed\"}";
                return jsonMetadata;
            }
        }
        return jsonMetadata;
    }

    @Transactional
    public void actionRequest(User user, TokenType tokenType, Map<String, Object> metadataMap) {
        byte[] tokenBytes = new byte[32];
        secureRandom.nextBytes(tokenBytes);
        String token = Base64.getUrlEncoder().encodeToString(tokenBytes);

        ActionToken actionToken = new ActionToken();
        actionToken.setTokenHash(HashManager.hash(tokenBytes));
        actionToken.setExpiresAt(tokenType == TokenType.RESET_PASSWORD ? LocalDateTime.now().plusMinutes(15) : LocalDateTime.now().plusMinutes(30));

        if(!metadataMap.isEmpty()) {
            String metaData = getMetadataJsonFromMap(metadataMap);
            if(metaData.equalsIgnoreCase("{\"error\": \"Serialization failed\"}")) throw new SerializationFailedException("Neplatný převod metadata.");
            actionToken.setMetadata(metaData);
        }
        actionToken.setTokenType(tokenType);
        actionToken.setRequestor(user);
        actionTokensRepository.save(actionToken);

        switch (tokenType) {
            case VERIFY_EMAIL:
                emailSenderService.sendEmail(metadataMap.get("newData").toString(), EmailType.MAIL_VERIFY, Map.of("user", user, "token", token));
                auditLogsService.log(
                        LogType.CHANGE_EMAIL_REQUEST,
                        user.getId(),
                        UUID.randomUUID().toString(),
                        new HashMap<>()
                );
                break;
            case RESET_PASSWORD:
                emailSenderService.sendEmail(user.getEmail(), EmailType.RESET_PASSWORD, Map.of("user", user, "token", token));
                auditLogsService.log(
                        LogType.RESET_PASSWORD_REQUEST,
                        user.getId(),
                        UUID.randomUUID().toString(),
                        new HashMap<>()
                );
                break;
        }
    }

    @Transactional
    public void useToken(String tokenString, TokenType correctType, String data) {
        String tokenHash = hashToken(tokenString);
        ActionToken actionToken = actionTokensRepository.lockByTokenHash(tokenHash).orElse(null);
        if(actionToken == null || actionToken.getExpiresAt().isBefore(LocalDateTime.now()) || actionToken.getTokenType() != correctType) throw new BadRequestException("Neplatný token!");
        if(actionToken.isUsed()) throw new ConflictException("Token byl již použit!");
        actionToken.setUsed(true);

        User user = actionToken.getRequestor();
        actionTokensRepository.findActionTokensByRequestor(user).forEach(actionToken1 -> {
            if(!actionToken1.getTokenHash().equals(tokenHash)) actionTokensRepository.delete(actionToken1);
        });

        if(actionToken.getTokenType() == TokenType.RESET_PASSWORD) {
            user.setNewPassword(data, auditLogsService, webConfig);
            presenceService.disconnectAll(user.getId(), false);
        }
        if(actionToken.getTokenType() == TokenType.VERIFY_EMAIL) {
            Map<String, String> metadata = objectMapper.readValue(
                    actionToken.getMetadata(),
                    new TypeReference<>() {
                    }
            );
            String newData = metadata.get("newData");
            if(userService.isEmailTaken(newData)) throw new ConflictException("Tento e-mail nelze nastavit.");
            user.setEmail(newData, auditLogsService);
        }
        userService.save(user);
        actionTokensRepository.save(actionToken);
    }

    @Transactional
    public String createBetaInviteToken(BetaSignUp betaSignUp, Duration validity) {
        actionTokensRepository.deleteByBetaSignUpAndTokenType(betaSignUp, TokenType.BETA_INVITE);

        byte[] tokenBytes = new byte[32];
        secureRandom.nextBytes(tokenBytes);

        ActionToken actionToken = new ActionToken();
        actionToken.setTokenHash(HashManager.hash(tokenBytes));
        actionToken.setTokenType(TokenType.BETA_INVITE);
        actionToken.setExpiresAt(LocalDateTime.now().plus(validity));
        actionToken.setBetaSignUp(betaSignUp);
        actionTokensRepository.save(actionToken);

        return Base64.getUrlEncoder().encodeToString(tokenBytes);
    }

    @Transactional
    public BetaSignUp consumeBetaInviteToken(String tokenString) {
        ActionToken actionToken = actionTokensRepository.lockByTokenHash(hashToken(tokenString)).orElse(null);
        if (actionToken == null
                || actionToken.getTokenType() != TokenType.BETA_INVITE
                || actionToken.getBetaSignUp() == null
                || actionToken.getExpiresAt().isBefore(LocalDateTime.now()))
            throw new BadRequestException("Pozvánka je neplatná, nebo jí vypršela platnost.");
        if (actionToken.isUsed()) throw new ConflictException("Pozvánka už byla použita. Přihlas se e-mailem a heslem.");

        actionToken.setUsed(true);
        actionTokensRepository.save(actionToken);
        return actionToken.getBetaSignUp();
    }

    private static String hashToken(String tokenString) {
        if (tokenString == null || tokenString.isBlank()) throw new BadRequestException("Neplatný token!");
        try {
            return HashManager.hash(Base64.getUrlDecoder().decode(tokenString.trim()));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Neplatný token!");
        }
    }


    @Scheduled(fixedDelay = 3_600_000)
    @Transactional
    public void cleanupExpiredTokens() {
        actionTokensRepository.deleteExpired(LocalDateTime.now());
    }


}

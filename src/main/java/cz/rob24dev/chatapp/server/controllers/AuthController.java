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
import cz.rob24dev.chatapp.server.dto.UserDto;
import cz.rob24dev.chatapp.server.dto.requests.AcceptInviteRequest;
import cz.rob24dev.chatapp.server.dto.requests.AuthorizationRequest;
import cz.rob24dev.chatapp.server.dto.responses.AcceptInviteResponse;
import cz.rob24dev.chatapp.server.dto.requests.ForgotPasswordRequest;
import cz.rob24dev.chatapp.server.dto.requests.RegisterRequest;
import cz.rob24dev.chatapp.server.dto.requests.ResetPasswordRequest;
import cz.rob24dev.chatapp.server.dto.responses.AuthorizationResponse;
import cz.rob24dev.chatapp.server.exceptions.BadCredentialsException;
import cz.rob24dev.chatapp.server.exceptions.BadRequestException;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.logs.LogType;
import cz.rob24dev.chatapp.server.models.tokens.TokenType;
import cz.rob24dev.chatapp.server.services.*;
import cz.rob24dev.chatapp.server.services.ActionTokensService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/v1/auth")
public class AuthController {

    private final AuditLogsService auditLogsService;
    private final UserService userService;
    private final AuthorizationService authorizationService;
    private final WebConfig webConfig;
    private final ActionTokensService actionTokensService;
    private final BetaSignUpService betaSignUpService;
    private final CaptchaService captchaService;
    @Value("${qero.terms.version}")
    private String termsVersion;

    public AuthController(UserService userService, AuthorizationService authorizationService, AuditLogsService auditLogsService, WebConfig webConfig, ActionTokensService actionTokensService, BetaSignUpService betaSignUpService, CaptchaService captchaService) {
        this.userService = userService;
        this.authorizationService = authorizationService;
        this.auditLogsService = auditLogsService;
        this.webConfig = webConfig;
        this.actionTokensService = actionTokensService;
        this.betaSignUpService = betaSignUpService;
        this.captchaService = captchaService;
    }

    /*
    @Transactional
    @PostMapping("/register")
    public ResponseEntity<?> register(@Valid @RequestBody AuthorizationRequest authorizationRequest, HttpServletRequest request) {
        captchaService.verify(authorizationRequest.getCaptchaToken(), request.getRemoteAddr());
        if(userService.getUserByEmail(authorizationRequest.getEmail()) != null) {
            throw new ConflictException("E-mail je již zaregistrovaný!");
        }
        User user = new User();
        user.setName(authorizationRequest.getName());
        user.setEmail(authorizationRequest.getEmail());
        user.setPasswordHash(webConfig.passwordEncoder().encode(authorizationRequest.getPassword()));
        user = userService.save(user);

        auditLogsService.log(
                LogType.REGISTER,
                user.getId(),
                UUID.randomUUID().toString(),
                new HashMap<>()
        );

        return ResponseEntity.status(HttpStatus.CREATED).body(new AuthorizationResponse(authorizationService.generateToken(user), UserDto.from(user)));
    }*/

    @PostMapping("/register")
    public ResponseEntity<?> register(@Valid @RequestBody RegisterRequest registerRequest, HttpServletRequest request) {
        captchaService.verify(registerRequest.getCaptchaToken(), request.getRemoteAddr());
        if (!registerRequest.getTermsVersion().equals(termsVersion))
            throw new BadRequestException("Souhlas byl udělen se starší verzí podmínek. Obnov stránku a zkus to znovu.");
        if (!registerRequest.isAgreeTerms() || !registerRequest.isAgeConfirmed())
            throw new BadRequestException("Bez souhlasu s podmínkami se registrovat nejde.");

        User user = betaSignUpService.register(
                registerRequest.getName(),
                registerRequest.getEmail(),
                registerRequest.getPassword(),
                registerRequest.isAgreeNews());
        String token = authorizationService.generateToken(user);
        return ResponseEntity.status(HttpStatus.CREATED).body(new AuthorizationResponse(token, UserDto.forSelf(user)));
    }

    @Transactional
    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody AuthorizationRequest authorizationRequest, HttpServletRequest request) {
        captchaService.verify(authorizationRequest.getCaptchaToken(), request.getRemoteAddr());
        cz.rob24dev.chatapp.server.models.User user = userService.getUserByEmail(authorizationRequest.getEmail());
        if(user == null) throw new BadCredentialsException("Neplatný e-mail, nebo heslo!");
        if(webConfig.passwordEncoder().matches(authorizationRequest.getPassword(), user.getPasswordHash())) {
            String token = authorizationService.generateToken(user);
            auditLogsService.log(
                    LogType.LOGIN,
                    user.getId(),
                    UUID.randomUUID().toString(),
                    new HashMap<>()
            );
            return ResponseEntity.status(HttpStatus.OK).body(new AuthorizationResponse(token, UserDto.forSelf(user)));
        } else throw new BadCredentialsException("Neplatný e-mail, nebo heslo!");
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<?> resetPasswordRequest(@Valid @RequestBody ForgotPasswordRequest forgotPasswordRequest, HttpServletRequest request) {
        captchaService.verify(forgotPasswordRequest.getCaptchaToken(), request.getRemoteAddr());
        User user = userService.getUserByEmail(forgotPasswordRequest.getEmail());
        if(user == null) return ResponseEntity.ok(Map.of("message", "Pokud účet s tímto e-mailem existuje, byl na něj zaslán odkaz na reset hesla."));
        actionTokensService.actionRequest(user, TokenType.RESET_PASSWORD, new HashMap<>());

        return ResponseEntity.ok(Map.of("message", "Pokud účet s tímto e-mailem existuje, byl na něj zaslán odkaz na reset hesla."));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<?> resetPassword(@Valid @RequestBody ResetPasswordRequest resetPasswordRequest) {
        actionTokensService.useToken(resetPasswordRequest.getToken(), TokenType.RESET_PASSWORD, resetPasswordRequest.getNewPassword());
        return ResponseEntity.ok(Map.of("message", "Reset hesla proběhl úspěšně."));
    }

    @PostMapping("/accept-invite")
    public ResponseEntity<?> acceptInvite(@Valid @RequestBody AcceptInviteRequest acceptInviteRequest) {
        User user = betaSignUpService.acceptInvite(
                acceptInviteRequest.getToken(),
                acceptInviteRequest.getName(),
                acceptInviteRequest.getPassword());
        String token = authorizationService.generateToken(user);
        return ResponseEntity.status(HttpStatus.CREATED).body(new AcceptInviteResponse(token, UserDto.forSelf(user), user.getEmail()));
    }
}

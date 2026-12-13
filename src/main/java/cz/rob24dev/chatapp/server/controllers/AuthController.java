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

import com.auth0.jwt.interfaces.DecodedJWT;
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
import cz.rob24dev.chatapp.server.models.Session;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.logs.LogType;
import cz.rob24dev.chatapp.server.models.tokens.TokenType;
import cz.rob24dev.chatapp.server.services.*;
import cz.rob24dev.chatapp.server.services.tokens.ActionTokensService;
import cz.rob24dev.chatapp.server.services.tokens.AuthorizationService;
import cz.rob24dev.chatapp.server.services.tokens.RefreshResult;
import cz.rob24dev.chatapp.server.services.tokens.SessionsService;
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
    private final SessionsService sessionsService;
    @Value("${qero.terms.version}")
    private String termsVersion;

    public AuthController(UserService userService, AuthorizationService authorizationService, AuditLogsService auditLogsService, WebConfig webConfig, ActionTokensService actionTokensService, BetaSignUpService betaSignUpService, CaptchaService captchaService, SessionsService sessionsService) {
        this.userService = userService;
        this.authorizationService = authorizationService;
        this.auditLogsService = auditLogsService;
        this.webConfig = webConfig;
        this.actionTokensService = actionTokensService;
        this.betaSignUpService = betaSignUpService;
        this.captchaService = captchaService;
        this.sessionsService = sessionsService;
    }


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
        Session session = sessionsService.createNew(user, registerRequest.isRemember(), request.getHeader("User-Agent"));
        String token = authorizationService.generateToken(session);
        return ResponseEntity.status(HttpStatus.CREATED).body(new AuthorizationResponse(token, UserDto.forSelf(user)));
    }

    @Transactional
    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody AuthorizationRequest authorizationRequest, HttpServletRequest request) {
        captchaService.verify(authorizationRequest.getCaptchaToken(), request.getRemoteAddr());
        cz.rob24dev.chatapp.server.models.User user = userService.getUserByEmail(authorizationRequest.getEmail());
        if(user == null) throw new BadCredentialsException("Neplatný e-mail, nebo heslo!");
        if(webConfig.passwordEncoder().matches(authorizationRequest.getPassword(), user.getPasswordHash())) {
            Session session = sessionsService.createNew(user, authorizationRequest.isRemember(), request.getHeader("User-Agent"));
            String token = authorizationService.generateToken(session);
            auditLogsService.log(
                    LogType.LOGIN,
                    user.getId(),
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
    public ResponseEntity<?> acceptInvite(@Valid @RequestBody AcceptInviteRequest acceptInviteRequest,
                                          @RequestHeader(value = "User-Agent", required = false) String userAgent) {
        User user = betaSignUpService.acceptInvite(
                acceptInviteRequest.getToken(),
                acceptInviteRequest.getName(),
                acceptInviteRequest.getPassword());

        Session session = sessionsService.createNew(user, acceptInviteRequest.isRemember(), userAgent);
        String token = authorizationService.generateToken(session);
        return ResponseEntity.status(HttpStatus.CREATED).body(new AcceptInviteResponse(token, UserDto.forSelf(user), user.getEmail()));
    }

    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(@RequestHeader(value = "Authorization", required = false) String authorization,
                                     @RequestHeader(value = "User-Agent", required = false) String userAgent) {
        DecodedJWT jwt = verifiedBearer(authorization);
        if (jwt == null) return unauthorized();

        UUID sessionId, tokenId, userId;
        try {
            sessionId = UUID.fromString(jwt.getClaim("sid").asString());
            tokenId = UUID.fromString(jwt.getId());
            userId = UUID.fromString(jwt.getClaim("ID").asString());
        } catch (NullPointerException | IllegalArgumentException e) {
            return unauthorized();
        }
        Integer version = jwt.getClaim("ver").asInt();

        RefreshResult result = sessionsService.refresh(sessionId, tokenId, userId, version == null ? 0 : version, userAgent);
        if (!result.ok()) return unauthorized();

        String token = authorizationService.generateToken(result.session());
        return ResponseEntity.ok(Map.of("token", token));
    }

    @PostMapping("/logout")
    public ResponseEntity<?> logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
        DecodedJWT jwt = verifiedBearer(authorization);
        if (jwt != null) {
            try {
                String sid = jwt.getClaim("sid").asString();
                String id = jwt.getClaim("ID").asString();
                if (sid != null && id != null) sessionsService.revoke(UUID.fromString(sid), UUID.fromString(id));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return ResponseEntity.noContent().build();
    }

    private DecodedJWT verifiedBearer(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) return null;
        return authorizationService.verifyIgnoringExpiry(authorization.substring(7));
    }

    private static ResponseEntity<Map<String, String>> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "Přihlášení vypršelo, přihlas se prosím znovu."));
    }
}

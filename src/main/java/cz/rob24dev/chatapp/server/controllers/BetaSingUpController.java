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

import cz.rob24dev.chatapp.server.dto.requests.BetaSignUpRequest;
import cz.rob24dev.chatapp.server.exceptions.BadRequestException;
import cz.rob24dev.chatapp.server.models.BetaSignUp;
import cz.rob24dev.chatapp.server.models.EmailType;
import cz.rob24dev.chatapp.server.models.logs.LogType;
import cz.rob24dev.chatapp.server.services.AuditLogsService;
import cz.rob24dev.chatapp.server.services.BetaSignUpService;
import cz.rob24dev.chatapp.server.services.EmailSenderService;
import cz.rob24dev.chatapp.server.utils.EmailUtils;
import cz.rob24dev.chatapp.server.services.CaptchaService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;


@RestController
@Slf4j
@RequestMapping("/v1/beta")
public class BetaSingUpController {

    private final BetaSignUpService betaSignUpService;
    private final EmailSenderService emailSenderService;
    private final AuditLogsService auditLogsService;
    private final CaptchaService captchaService;
    @Value("${qero.terms.version}")
    private String termsVersion;

    public BetaSingUpController(BetaSignUpService betaSignUpService, EmailSenderService emailSenderService, AuditLogsService auditLogsService, CaptchaService captchaService) {
        this.betaSignUpService = betaSignUpService;
        this.emailSenderService = emailSenderService;
        this.auditLogsService = auditLogsService;
        this.captchaService = captchaService;
    }

    @PostMapping("/signup")
    public ResponseEntity<?> betaSignUp(@Valid @RequestBody BetaSignUpRequest betaSignUpRequest, HttpServletRequest request) {
        captchaService.verify(betaSignUpRequest.getCaptchaToken(), request.getRemoteAddr());
        String email = EmailUtils.normalize(betaSignUpRequest.getEmail());
        Optional<BetaSignUp> optionalBetaSignUp = betaSignUpService.getSignUpByEmail(email);
        if (optionalBetaSignUp.isPresent()) throw new BadRequestException("Tento e-mail je již zaregistrován.");
        if(!betaSignUpRequest.getTermsVersion().equals(termsVersion)) throw new BadRequestException("Souhlas byl udělen se starší verzí podmínek. Obnov stránku a zkus to znovu.");
        if(!betaSignUpRequest.isAgeConfirmed() || !betaSignUpRequest.isAgreeTerms()) throw new BadRequestException("Bez souhlasu s podmínkami se do bety zapsat nejde.");

        BetaSignUp betaSignUp = new BetaSignUp();
        betaSignUp.setEmail(email);
        betaSignUp.setAgreeNews(betaSignUpRequest.isAgreeNews());
        betaSignUp.setSignedUpAt(LocalDateTime.now());
        betaSignUp.setTermsVersion(betaSignUpRequest.getTermsVersion());

        betaSignUpService.saveBetaSignUp(betaSignUp);
        try {
            emailSenderService.sendEmail(email, EmailType.BETA_VERIFY, new HashMap<>());
        } catch (Exception e) {
            log.warn("Beta signup {}: confirmation e-mail failed: {}", betaSignUp.getId(), e.getMessage());
        }
        auditLogsService.log(
                LogType.BETA_SIGN_UP,
                null,
                UUID.randomUUID().toString(),
                Map.of(
                        "betaId", betaSignUp.getId())
        );
        return ResponseEntity.ok(Map.of("message", "Registrace do beta programu proběhla úspěšně. Na e-mail ti přišlo potvrzení."));
    }
}

/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.config;

import cz.rob24dev.chatapp.server.models.BetaSignUp;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.repositories.BetaSignUpRepository;
import cz.rob24dev.chatapp.server.repositories.UserRepository;
import cz.rob24dev.chatapp.server.utils.Utils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Idempotent startup migration that computes blind-index hashes for legacy User/BetaSignUp rows
 * and encrypts their email/name columns with the HKDF-derived AES-256-GCM {@code v2:} format.
 */
@Component
@Slf4j
public class CryptoMigrationRunner {

    private final UserRepository userRepository;
    private final BetaSignUpRepository betaSignUpRepository;
    private final DataEncryption dataEncryption;

    @Value("${qero.crypto.migrate-on-startup:true}")
    private boolean migrateOnStartup;

    public CryptoMigrationRunner(UserRepository userRepository,
                                 BetaSignUpRepository betaSignUpRepository,
                                 DataEncryption dataEncryption) {
        this.userRepository = userRepository;
        this.betaSignUpRepository = betaSignUpRepository;
        this.dataEncryption = dataEncryption;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void backfillEncryptedFields() {
        if (!migrateOnStartup) return;

        List<User> users = userRepository.findUsersWithoutEmailHash();
        for (User user : users) {
            String normalized = Utils.normalizeEmail(user.getEmail());
            if (normalized != null) {
                user.setEmailHash(dataEncryption.blindIndex("user-email", normalized));
                user.setEmail(normalized);
            }
            userRepository.save(user);
        }
        if (!users.isEmpty()) {
            log.info("Crypto migration: encrypted and indexed {} user records", users.size());
        }

        List<BetaSignUp> signUps = betaSignUpRepository.findWithoutEmailHash();
        for (BetaSignUp signUp : signUps) {
            String normalized = Utils.normalizeEmail(signUp.getEmail());
            if (normalized != null) {
                signUp.setEmailHash(dataEncryption.blindIndex("beta-email", normalized));
                signUp.setEmail(normalized);
            }
            betaSignUpRepository.save(signUp);
        }
        if (!signUps.isEmpty()) {
            log.info("Crypto migration: encrypted and indexed {} beta signup records", signUps.size());
        }
    }
}

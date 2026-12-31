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
import cz.rob24dev.chatapp.server.exceptions.ResourceNotFoundException;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.UserStates;
import cz.rob24dev.chatapp.server.repositories.UserRepository;
import cz.rob24dev.chatapp.server.utils.FriendCodes;
import cz.rob24dev.chatapp.server.utils.Utils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@Slf4j
public class UserService {

    private final UserRepository userRepository;
    private final DataEncryption dataEncryption;

    public UserService(UserRepository userRepository, DataEncryption dataEncryption) {
        this.userRepository = userRepository;
        this.dataEncryption = dataEncryption;
    }

    private Optional<User> findByNormalizedEmail(String email) {
        String normalized = Utils.normalizeEmail(email);
        if (normalized == null || normalized.isBlank()) return Optional.empty();
        String hash = dataEncryption.blindIndex("user-email", normalized);
        return userRepository.findUserByEmailHash(hash)
                .or(() -> userRepository.findUserByEmail(normalized));
    }

    public User getUserByEmail(String email) {
        Optional<User> optionalUser = findByNormalizedEmail(email);
        if(optionalUser.isEmpty() || optionalUser.get().isDeleted()) return null;
        return optionalUser.get();
    }

    public User getUserById(UUID id) {
        Optional<User> optionalUser = userRepository.findUserById(id);
        if(optionalUser.isEmpty() || optionalUser.get().isDeleted()) throw new ResourceNotFoundException("Uživatel nebyl nalezen.");
        return optionalUser.get();
    }

    public Optional<User> findActiveUser(UUID id) {
        return userRepository.findUserById(id).filter(user -> !user.isDeleted());
    }

    public Optional<User> findUserIncludingDeleted(UUID id) {
        return userRepository.findUserById(id);
    }

    public User getUserByFriendCode(String rawCode) {
        String code = FriendCodes.normalize(rawCode);
        if (code == null) return null;
        return userRepository.findUserByFriendCode(code).filter(user -> !user.isDeleted()).orElse(null);
    }

    public void assignNewFriendCode(User user) {
        String code;
        do {
            code = FriendCodes.generate();
        } while (userRepository.existsByFriendCode(code));
        user.setFriendCode(code);
    }

    @Transactional
    public String regenerateFriendCode(UUID userId) {
        User user = getUserById(userId);
        assignNewFriendCode(user);
        userRepository.save(user);
        return user.getFriendCode();
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void backfillFriendCodes() {
        List<User> users = userRepository.findActiveUsersWithoutFriendCode();
        for (User user : users) {
            assignNewFriendCode(user);
            userRepository.save(user);
        }
        if (!users.isEmpty()) log.info("Friend codes: assigned to {} existing users", users.size());
    }

    public boolean isEmailTaken(String email) {
        return findByNormalizedEmail(email).isPresent();
    }

    public User save(User user) {
        return userRepository.save(user);
    }

    @Transactional
    public boolean updateFinalState(UUID userId, UserStates.UserState state) {
        return userRepository.updateFinalState(userId, state) > 0;
    }

    @Transactional
    public int resetAllFinalStates() {
        return userRepository.resetAllFinalStates(UserStates.UserState.OFFLINE);
    }
}

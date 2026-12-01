/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.repositories;

import cz.rob24dev.chatapp.server.models.BetaSignUp;
import cz.rob24dev.chatapp.server.models.tokens.ActionToken;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.tokens.TokenType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface ActionTokensRepository extends JpaRepository<ActionToken, String> {

    Optional<ActionToken> findActionTokenByTokenHash(String tokenHash);
    List<ActionToken> findActionTokensByRequestor(User user);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM ActionToken t WHERE t.tokenHash = :tokenHash")
    Optional<ActionToken> lockByTokenHash(@Param("tokenHash") String tokenHash);

    @Modifying
    @Query("DELETE FROM ActionToken t WHERE t.betaSignUp = :betaSignUp AND t.tokenType = :tokenType")
    void deleteByBetaSignUpAndTokenType(@Param("betaSignUp") BetaSignUp betaSignUp, @Param("tokenType") TokenType tokenType);

    @Modifying
    @Query("DELETE FROM ActionToken t WHERE t.requestor = :user")
    void deleteAllOfRequestor(@Param("user") User user);

    @Modifying
    @Query("DELETE FROM ActionToken t WHERE t.expiresAt < :before")
    void deleteExpired(@Param("before") LocalDateTime before);
}

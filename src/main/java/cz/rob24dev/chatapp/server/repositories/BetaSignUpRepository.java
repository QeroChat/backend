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
import cz.rob24dev.chatapp.server.models.User;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BetaSignUpRepository extends JpaRepository<BetaSignUp, UUID> {
    Optional<BetaSignUp> findByEmail(String email);
    Optional<BetaSignUp> findByEmailHash(String emailHash);
    @Query("select b from BetaSignUp b where b.emailHash is null")
    List<BetaSignUp> findWithoutEmailHash();
    List<BetaSignUp> findByBetaUserIsNullAndInvitedAtIsNullOrderBySignedUpAtAsc(Pageable pageable);

    @Modifying
    @Query("delete from BetaSignUp b where b.betaUser = :user")
    void deleteByBetaUser(@Param("user") User user);
}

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

import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.UserStates;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findUserByEmail(String email);
    Optional<User> findUserByEmailHash(String emailHash);
    Optional<User> findUserById(UUID id);

    @Query("select u from User u where u.emailHash is null")
    List<User> findUsersWithoutEmailHash();

    Optional<User> findUserByFriendCode(String friendCode);
    boolean existsByFriendCode(String friendCode);

    @Query("select u from User u where u.friendCode is null and u.isDeleted = false")
    List<User> findActiveUsersWithoutFriendCode();

    @Modifying
    @Query("update User u set u.finalState = :state where u.id = :id and (u.finalState is null or u.finalState <> :state)")
    int updateFinalState(@Param("id") UUID id, @Param("state") UserStates.UserState state);

    @Modifying
    @Query("update User u set u.finalState = :state where u.finalState is null or u.finalState <> :state")
    int resetAllFinalStates(@Param("state") UserStates.UserState state);

    @Query("select count(u) from User u where u.avatarUrl like :pattern or u.bannerUrl like :pattern")
    long countUsingFile(@Param("pattern") String pattern);

    @Query("select u.avatarUrl from User u where u.avatarUrl is not null")
    List<String> findAllAvatarUrls();

    @Query("select u.bannerUrl from User u where u.bannerUrl is not null")
    List<String> findAllBannerUrls();
}

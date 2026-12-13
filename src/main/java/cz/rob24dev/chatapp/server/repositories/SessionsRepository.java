/*
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.repositories;

import cz.rob24dev.chatapp.server.models.Session;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SessionsRepository extends JpaRepository<Session, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "3000"))
    @Query("select s from Session s join fetch s.user where s.id = :id")
    Optional<Session> findByIdForUpdate(@Param("id") UUID id);

    @Query("select s from Session s where s.user.id = :userId and s.revokedAt is null")
    List<Session> findNotRevokedByUserId(@Param("userId") UUID userId);

    @Query("select s.id from Session s where s.revokedAt > :since")
    List<UUID> findIdsRevokedSince(@Param("since") LocalDateTime since);

    @Modifying
    @Query("""
            delete from Session s
            where s.revokedAt < :revokedBefore
               or (s.remember = true and s.createdAt < :rememberCreatedBefore)
               or (s.remember = false and s.createdAt < :createdBefore)
               or s.lastUsedAt < :lastUsedBefore
            """)
    int deleteFinished(@Param("revokedBefore") LocalDateTime revokedBefore,
                       @Param("rememberCreatedBefore") LocalDateTime rememberCreatedBefore,
                       @Param("createdBefore") LocalDateTime createdBefore,
                       @Param("lastUsedBefore") LocalDateTime lastUsedBefore);
}

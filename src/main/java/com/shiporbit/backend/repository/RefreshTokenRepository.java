package com.shiporbit.backend.repository;

import com.shiporbit.backend.entity.RefreshTokenEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshTokenEntity, UUID> {

    // TOKEN_HASH is UNIQUE -> indexed.
    Optional<RefreshTokenEntity> findByTokenHash(String tokenHash);

    /** Revokes every still-active refresh token of a user (token reuse detected). Uses SO_IDX_REFRESH_TOKEN_USER. */
    @Modifying
    @Query("UPDATE RefreshTokenEntity t SET t.revokedAt = :now WHERE t.userId = :userId AND t.revokedAt IS NULL")
    int revokeAllForUser(@Param("userId") UUID userId, @Param("now") LocalDateTime now);
}

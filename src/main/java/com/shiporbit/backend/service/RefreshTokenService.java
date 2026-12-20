package com.shiporbit.backend.service;

import com.shiporbit.backend.entity.RefreshTokenEntity;
import com.shiporbit.backend.exception.UnauthorizedException;
import com.shiporbit.backend.logging.Flow;
import com.shiporbit.backend.repository.RefreshTokenRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Refresh tokens (TECH-4): opaque random strings, stored as SHA-256 hashes in SO_REFRESH_TOKEN.
 * <ul>
 *   <li>issue: on login.</li>
 *   <li>rotate: each refresh revokes the presented token and issues a new one (single use).</li>
 *   <li>Reuse of an already-revoked token = likely theft: every active token of that user is revoked.</li>
 *   <li>revoke: on logout.</li>
 * </ul>
 */
@Service
public class RefreshTokenService {

    private static final Logger LOGGER = LoggerFactory.getLogger(RefreshTokenService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int TOKEN_BYTES = 32;   // 256 bits

    private final RefreshTokenRepository repository;
    private final Duration lifetime;
    private final Clock clock;

    @Autowired   // two constructors: Spring uses this one, tests use the package-private one
    public RefreshTokenService(RefreshTokenRepository repository,
                               @Value("${jwt.refresh-expiration-days:7}") long refreshExpirationDays) {
        this(repository, Duration.ofDays(refreshExpirationDays), Clock.systemDefaultZone());
    }

    RefreshTokenService(RefreshTokenRepository repository, Duration lifetime, Clock clock) {
        this.repository = repository;
        this.lifetime = lifetime;
        this.clock = clock;
    }

    /** Result of a successful rotation: whose token it was and the new raw token. */
    public record Rotation(UUID userId, String refreshToken) { }

    public long lifetimeSeconds() {
        return lifetime.toSeconds();
    }

    /** New refresh token for the user; returns the raw token (only its hash is stored). */
    @Transactional
    public String issue(UUID userId) {
        String raw = newRawToken();
        LocalDateTime now = LocalDateTime.now(clock);
        RefreshTokenEntity e = new RefreshTokenEntity();
        e.setUserId(userId);
        e.setTokenHash(hash(raw));
        e.setCreatedAt(now);
        e.setExpiresAt(now.plus(lifetime));
        repository.save(e);
        return raw;
    }

    /**
     * Valid token -> revoked and replaced by a new one. Unknown / expired -> 401. Already revoked -> all of the
     * user's tokens revoked, then 401 (noRollbackFor keeps that revocation).
     */
    @Transactional(noRollbackFor = UnauthorizedException.class)
    public Rotation rotate(String rawToken) {
        LocalDateTime now = LocalDateTime.now(clock);
        RefreshTokenEntity current = repository.findByTokenHash(hash(rawToken))
                .orElseThrow(() -> new UnauthorizedException("Invalid refresh token"));
        if (current.getRevokedAt() != null) {
            int revoked = repository.revokeAllForUser(current.getUserId(), now);
            LOGGER.warn("Refresh token reuse for user {} - {} active token(s) revoked", current.getUserId(), revoked);
            throw new UnauthorizedException("Refresh token already used - please log in again");
        }
        if (!current.isActive(now)) {
            throw new UnauthorizedException("Refresh token expired - please log in again");
        }
        current.setRevokedAt(now);
        repository.save(current);
        String next = issue(current.getUserId());
        Flow.step(LOGGER, "Refresh: token rotated for user {}", current.getUserId());
        return new Rotation(current.getUserId(), next);
    }

    /** Logout: revokes the token if it exists, is active and belongs to the user. Anything else is ignored. */
    @Transactional
    public void revoke(String rawToken, UUID userId) {
        LocalDateTime now = LocalDateTime.now(clock);
        repository.findByTokenHash(hash(rawToken))
                .filter(t -> t.getUserId().equals(userId) && t.isActive(now))
                .ifPresent(t -> {
                    t.setRevokedAt(now);
                    repository.save(t);
                });
    }
    /** Logout (public): revokes the token if it exists and is active. Unknown/used token: ignored. */
    @Transactional
    public void revoke(String rawToken) {
        LocalDateTime now = LocalDateTime.now(clock);
        repository.findByTokenHash(hash(rawToken))
                .filter(t -> t.isActive(now))
                .ifPresent(t -> {
                    t.setRevokedAt(now);
                    repository.save(t);
                    Flow.step(LOGGER, "Logout: refresh token revoked for user {}", t.getUserId());
                });
    }

    static String newRawToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** SHA-256 as 64 lower-case hex chars (fits TOKEN_HASH VARCHAR(64)). */
    static String hash(String rawToken) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}

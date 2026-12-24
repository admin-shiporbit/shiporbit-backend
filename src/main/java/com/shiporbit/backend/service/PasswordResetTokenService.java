package com.shiporbit.backend.service;

import com.shiporbit.backend.entity.PasswordResetTokenEntity;
import com.shiporbit.backend.repository.PasswordResetTokenRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * TECH-9 password reset tokens: random token in the email link, only its SHA-256 hash in SO_PASSWORD_RESET_TOKEN.
 * Lifetime auth.password-reset-minutes. Same rate limit as verification resend, but checked silently.
 */
@Service
public class PasswordResetTokenService {

    public record IssuedToken(UUID id, String rawToken) {}

    private final PasswordResetTokenRepository repository;
    private final Duration lifetime;
    private final Duration minInterval;
    private final int maxPerDay;
    private final Clock clock;

    @Autowired
    public PasswordResetTokenService(PasswordResetTokenRepository repository,
                                     @Value("${auth.password-reset-minutes:30}") long minutes,
                                     @Value("${auth.resend-min-interval-seconds:60}") long minIntervalSeconds,
                                     @Value("${auth.resend-max-per-day:5}") int maxPerDay) {
        this(repository, Duration.ofMinutes(minutes), Duration.ofSeconds(minIntervalSeconds), maxPerDay,
                Clock.systemDefaultZone());
    }

    PasswordResetTokenService(PasswordResetTokenRepository repository, Duration lifetime,
                              Duration minInterval, int maxPerDay, Clock clock) {
        this.repository = repository;
        this.lifetime = lifetime;
        this.minInterval = minInterval;
        this.maxPerDay = maxPerDay;
        this.clock = clock;
    }

    /** Stores a new token; returns its row id (for the email key) and the raw token (for the link). */
    public IssuedToken create(UUID userId) {
        String raw = RefreshTokenService.newRawToken();
        LocalDateTime now = LocalDateTime.now(clock);
        PasswordResetTokenEntity e = new PasswordResetTokenEntity();
        e.setUserId(userId);
        e.setTokenHash(RefreshTokenService.hash(raw));
        e.setCreatedAt(now);
        e.setExpiresAt(now.plus(lifetime));
        PasswordResetTokenEntity saved = repository.save(e);
        return new IssuedToken(saved.getId(), raw);
    }

    /** false = last link less than a minute ago, or too many today. Caller skips silently. */
    public boolean isAllowed(UUID userId) {
        LocalDateTime now = LocalDateTime.now(clock);
        boolean tooSoon = repository.findTopByUserIdOrderByCreatedAtDesc(userId)
                .map(last -> last.getCreatedAt().isAfter(now.minus(minInterval)))
                .orElse(false);
        if (tooSoon) {
            return false;
        }
        return repository.countByUserIdAndCreatedAtAfter(userId, now.minusHours(24)) < maxPerDay;
    }

    public long lifetimeMinutes() {
        return lifetime.toMinutes();
    }
}
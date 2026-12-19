package com.shiporbit.backend.service;

import com.shiporbit.backend.entity.EmailVerificationTokenEntity;
import com.shiporbit.backend.exception.TooManyRequestsException;
import com.shiporbit.backend.repository.EmailVerificationTokenRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Email verification tokens (TECH-5). Same scheme as refresh tokens: a random opaque string is sent to
 * the user, only its SHA-256 hash is stored in SO_EMAIL_VERIFICATION_TOKEN. Lifetime auth.email-verification-hours.
 * Consuming the token (verify endpoint) is a separate ticket.
 */
@Service
public class EmailVerificationTokenService {

    public record IssuedToken(UUID id, String rawToken) {}
    private final EmailVerificationTokenRepository repository;
    private final Duration lifetime;
    private final Clock clock;

    private final Duration resendMinInterval;
    private final int resendMaxPerDay;

    @Autowired
    public EmailVerificationTokenService(EmailVerificationTokenRepository repository,
                                         @Value("${auth.email-verification-hours:24}") long hours,
                                         @Value("${auth.resend-min-interval-seconds:60}") long minIntervalSeconds,
                                         @Value("${auth.resend-max-per-day:5}") int maxPerDay) {
        this(repository, Duration.ofHours(hours), Duration.ofSeconds(minIntervalSeconds), maxPerDay,
                Clock.systemDefaultZone());
    }

    EmailVerificationTokenService(EmailVerificationTokenRepository repository, Duration lifetime,
                                  Duration resendMinInterval, int resendMaxPerDay, Clock clock) {
        this.repository = repository;
        this.lifetime = lifetime;
        this.resendMinInterval = resendMinInterval;
        this.resendMaxPerDay = resendMaxPerDay;
        this.clock = clock;
    }

    /** Stores a new token for the user and returns the raw token (only its hash is saved). */
    public IssuedToken create(UUID userId) {
        String raw = RefreshTokenService.newRawToken();
        LocalDateTime now = LocalDateTime.now(clock);
        EmailVerificationTokenEntity e = new EmailVerificationTokenEntity();
        e.setUserId(userId);
        e.setTokenHash(RefreshTokenService.hash(raw));
        e.setCreatedAt(now);
        e.setExpiresAt(now.plus(lifetime));
        EmailVerificationTokenEntity saved = repository.save(e);
        return new IssuedToken(saved.getId(), raw);    }

    public long lifetimeHours() {
        return lifetime.toHours();
    }

    /** Throws 429 if the last link was sent too recently or too many were sent in 24 h. */
    public void checkResendAllowed(UUID userId) {
        LocalDateTime now = LocalDateTime.now(clock);

        repository.findTopByUserIdOrderByCreatedAtDesc(userId).ifPresent(last -> {
            if (last.getCreatedAt().isAfter(now.minus(resendMinInterval))) {
                throw new TooManyRequestsException("Please wait a minute before requesting another link");
            }
        });

        if (repository.countByUserIdAndCreatedAtAfter(userId, now.minusHours(24)) >= resendMaxPerDay) {
            throw new TooManyRequestsException("Too many verification emails today, please try tomorrow");
        }
    }
}

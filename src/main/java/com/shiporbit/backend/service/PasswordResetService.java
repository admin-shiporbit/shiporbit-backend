package com.shiporbit.backend.service;

import com.shiporbit.backend.entity.PasswordResetTokenEntity;
import com.shiporbit.backend.entity.UserStatus;
import com.shiporbit.backend.entity.Users;
import com.shiporbit.backend.event.PasswordResetRequestedEvent;
import com.shiporbit.backend.exception.InvalidResetTokenException;
import com.shiporbit.backend.logging.Flow;
import com.shiporbit.backend.logging.Mask;
import com.shiporbit.backend.repository.PasswordResetTokenRepository;
import com.shiporbit.backend.repository.RefreshTokenRepository;
import com.shiporbit.backend.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * TECH-9 forgot / reset password.
 * forgotPassword: same outcome for every email (caller always answers 202); a link is sent only to an ACTIVE or
 * PENDING_VERIFICATION user within the rate limit. Rate limit hit = skipped silently (a 429 would reveal the account).
 * resetPassword: token single use + expiry (atomic UPDATE), new password, lock/counter cleared, all reset links and
 * all refresh tokens revoked. A PENDING user becomes ACTIVE: the emailed link proves they own the address.
 */
@Service
public class PasswordResetService {

    private static final Logger LOGGER = LoggerFactory.getLogger(PasswordResetService.class);

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final PasswordResetTokenService tokenService;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final ApplicationEventPublisher eventPublisher;

    public PasswordResetService(UserRepository userRepository,
                                PasswordResetTokenRepository tokenRepository,
                                PasswordResetTokenService tokenService,
                                RefreshTokenRepository refreshTokenRepository,
                                PasswordEncoder passwordEncoder,
                                ApplicationEventPublisher eventPublisher) {
        this.userRepository = userRepository;
        this.tokenRepository = tokenRepository;
        this.tokenService = tokenService;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public void forgotPassword(String email) {
        String normalized = email.trim().toLowerCase(Locale.ROOT);

        Optional<Users> found = userRepository.findByEmailIgnoreCase(normalized);
        if (found.isEmpty() || !eligible(found.get().getStatus())) {
            Flow.step(LOGGER, "Forgot password: nothing to send for {}", Mask.email(normalized));
            return;
        }
        Users user = found.get();

        if (!tokenService.isAllowed(user.getId())) {
            Flow.step(LOGGER, "Forgot password: rate limit reached for user {}, skipped", user.getId());
            return;
        }

        tokenRepository.markAllUsedForUser(user.getId(), LocalDateTime.now());   // only the newest link works
        PasswordResetTokenService.IssuedToken issued = tokenService.create(user.getId());
        eventPublisher.publishEvent(new PasswordResetRequestedEvent(user.getId(), user.getEmail(),
                user.getFullName(), issued.rawToken(), issued.id()));
        Flow.step(LOGGER, "Forgot password: reset link queued for user {}", user.getId());
    }

    @Transactional
    public void resetPassword(String token, String newPassword) {
        if (token == null || token.isBlank()) {
            throw new InvalidResetTokenException("Reset token is missing");
        }
        String hash = RefreshTokenService.hash(token);
        LocalDateTime now = LocalDateTime.now();

        // single use: 0 rows = wrong / already used / expired
        if (tokenRepository.markUsed(hash, now) == 0) {
            throw new InvalidResetTokenException("Reset link is invalid or expired");
        }
        PasswordResetTokenEntity row = tokenRepository.findByTokenHash(hash)
                .orElseThrow(() -> new InvalidResetTokenException("Reset link is invalid or expired"));
        UUID userId = row.getUserId();
        Users user = userRepository.findById(userId)
                .orElseThrow(() -> new InvalidResetTokenException("Reset link is invalid or expired"));
        if (!eligible(user.getStatus())) {   // blocked by an admin after the link was sent
            throw new InvalidResetTokenException("Reset link is invalid or expired");
        }

        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);
        if (user.getStatus() == UserStatus.PENDING_VERIFICATION) {
            user.setStatus(UserStatus.ACTIVE);
            user.setEmailVerifiedAt(now);
        }
        userRepository.save(user);

        tokenRepository.markAllUsedForUser(userId, now);
        int revoked = refreshTokenRepository.revokeAllForUser(userId, now);
        Flow.step(LOGGER, "Reset password: user {} password changed, {} refresh token(s) revoked", userId, revoked);
    }

    private static boolean eligible(UserStatus status) {
        return status == UserStatus.ACTIVE || status == UserStatus.PENDING_VERIFICATION;
    }
}

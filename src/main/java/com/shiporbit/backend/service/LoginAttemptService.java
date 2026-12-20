package com.shiporbit.backend.service;

import com.shiporbit.backend.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * TECH-7 lockout: after auth.login-max-failed-attempts wrong passwords in a row the account is locked
 * for auth.login-lock-minutes (SO_USERS.LOCKED_UNTIL). It unlocks itself when that time passes.
 */
@Service
public class LoginAttemptService {

    private final UserRepository userRepository;
    private final int maxFailedAttempts;
    private final Duration lockDuration;
    private final Clock clock;

    @Autowired
    public LoginAttemptService(UserRepository userRepository,
                               @Value("${auth.login-max-failed-attempts:5}") int maxFailedAttempts,
                               @Value("${auth.login-lock-minutes:15}") long lockMinutes) {
        this(userRepository, maxFailedAttempts, Duration.ofMinutes(lockMinutes), Clock.systemDefaultZone());
    }

    LoginAttemptService(UserRepository userRepository, int maxFailedAttempts, Duration lockDuration, Clock clock) {
        this.userRepository = userRepository;
        this.maxFailedAttempts = maxFailedAttempts;
        this.lockDuration = lockDuration;
        this.clock = clock;
    }

    /** Wrong password: +1, and lock when the limit is reached. Unknown email: no row, nothing happens. */
    @Transactional
    public void onFailure(String email) {
        LocalDateTime now = LocalDateTime.now(clock);
        userRepository.recordFailedLogin(email, maxFailedAttempts, now.plus(lockDuration), now);
    }

    /** Correct password: reset counter and lock, set last login time. */
    @Transactional
    public void onSuccess(UUID userId) {
        userRepository.recordSuccessfulLogin(userId, LocalDateTime.now(clock));
    }
}
package com.shiporbit.backend.service;

import com.shiporbit.backend.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** TECH-7 (unit): the lock rule handed to the atomic UPDATE queries. */
class LoginAttemptServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-24T10:00:00Z"), ZoneId.of("UTC"));
    private static final LocalDateTime NOW = LocalDateTime.now(CLOCK);

    private final UserRepository users = mock(UserRepository.class);
    private final LoginAttemptService service = new LoginAttemptService(users, 5, Duration.ofMinutes(15), CLOCK);

    @Test
    void failurePassesLimitAndLockUntil() {
        service.onFailure("saurabh@example.com");
        verify(users).recordFailedLogin("saurabh@example.com", 5, NOW.plusMinutes(15), NOW);
    }

    @Test
    void successResetsCounterAndSetsLastLogin() {
        UUID id = UUID.randomUUID();
        service.onSuccess(id);
        verify(users).recordSuccessfulLogin(id, NOW);
    }
}

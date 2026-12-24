package com.shiporbit.backend.service;

import com.shiporbit.backend.entity.PasswordResetTokenEntity;
import com.shiporbit.backend.repository.PasswordResetTokenRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** TECH-9 (unit): reset token storage (30 min) and the silent rate limit. */
class PasswordResetTokenServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-24T10:00:00Z"), ZoneId.of("UTC"));
    private static final LocalDateTime NOW = LocalDateTime.now(CLOCK);
    private static final UUID USER = UUID.randomUUID();

    private final PasswordResetTokenRepository repo = mock(PasswordResetTokenRepository.class);
    private final PasswordResetTokenService service =
            new PasswordResetTokenService(repo, Duration.ofMinutes(30), Duration.ofSeconds(60), 5, CLOCK);

    private static PasswordResetTokenEntity createdAt(LocalDateTime time) {
        PasswordResetTokenEntity e = new PasswordResetTokenEntity();
        e.setCreatedAt(time);
        return e;
    }

    @Test
    void createStoresHashWith30MinuteExpiry() {
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        PasswordResetTokenService.IssuedToken issued = service.create(USER);
        ArgumentCaptor<PasswordResetTokenEntity> saved = ArgumentCaptor.forClass(PasswordResetTokenEntity.class);
        verify(repo).save(saved.capture());
        assertEquals(RefreshTokenService.hash(issued.rawToken()), saved.getValue().getTokenHash());
        assertEquals(NOW.plusMinutes(30), saved.getValue().getExpiresAt());
        assertEquals(30, service.lifetimeMinutes());
    }

    @Test
    void firstRequestIsAllowed() {
        when(repo.findTopByUserIdOrderByCreatedAtDesc(USER)).thenReturn(Optional.empty());
        when(repo.countByUserIdAndCreatedAtAfter(USER, NOW.minusHours(24))).thenReturn(0L);
        assertTrue(service.isAllowed(USER));
    }

    @Test
    void withinAMinuteIsRefused() {
        when(repo.findTopByUserIdOrderByCreatedAtDesc(USER)).thenReturn(Optional.of(createdAt(NOW.minusSeconds(10))));
        assertFalse(service.isAllowed(USER));
    }

    @Test
    void fivePerDayIsTheMaximum() {
        when(repo.findTopByUserIdOrderByCreatedAtDesc(USER)).thenReturn(Optional.of(createdAt(NOW.minusHours(1))));
        when(repo.countByUserIdAndCreatedAtAfter(USER, NOW.minusHours(24))).thenReturn(5L);
        assertFalse(service.isAllowed(USER));
    }
}

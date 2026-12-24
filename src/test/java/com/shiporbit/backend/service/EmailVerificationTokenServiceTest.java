package com.shiporbit.backend.service;

import com.shiporbit.backend.entity.EmailVerificationTokenEntity;
import com.shiporbit.backend.exception.TooManyRequestsException;
import com.shiporbit.backend.repository.EmailVerificationTokenRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** TECH-5/6 (unit): verification token storage and the resend rate limit. */
class EmailVerificationTokenServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-24T10:00:00Z"), ZoneId.of("UTC"));
    private static final LocalDateTime NOW = LocalDateTime.now(CLOCK);
    private static final UUID USER = UUID.randomUUID();

    private final EmailVerificationTokenRepository repo = mock(EmailVerificationTokenRepository.class);
    private final EmailVerificationTokenService service =
            new EmailVerificationTokenService(repo, Duration.ofHours(24), Duration.ofSeconds(60), 5, CLOCK);

    private static EmailVerificationTokenEntity createdAt(LocalDateTime time) {
        EmailVerificationTokenEntity e = new EmailVerificationTokenEntity();
        e.setCreatedAt(time);
        return e;
    }

    @Test
    void createStoresOnlyTheHashWith24hExpiry() {
        when(repo.save(any())).thenAnswer(inv -> { EmailVerificationTokenEntity e = inv.getArgument(0); e.setId(UUID.randomUUID()); return e; });
        EmailVerificationTokenService.IssuedToken issued = service.create(USER);

        ArgumentCaptor<EmailVerificationTokenEntity> saved = ArgumentCaptor.forClass(EmailVerificationTokenEntity.class);
        verify(repo).save(saved.capture());
        assertEquals(RefreshTokenService.hash(issued.rawToken()), saved.getValue().getTokenHash());
        assertNotEquals(issued.rawToken(), saved.getValue().getTokenHash());
        assertEquals(NOW.plusHours(24), saved.getValue().getExpiresAt());
        assertEquals(saved.getValue().getId(), issued.id());
    }

    @Test
    void resendWithinAMinuteIs429() {
        when(repo.findTopByUserIdOrderByCreatedAtDesc(USER)).thenReturn(Optional.of(createdAt(NOW.minusSeconds(30))));
        assertThrows(TooManyRequestsException.class, () -> service.checkResendAllowed(USER));
    }

    @Test
    void sixthLinkInADayIs429() {
        when(repo.findTopByUserIdOrderByCreatedAtDesc(USER)).thenReturn(Optional.of(createdAt(NOW.minusMinutes(10))));
        when(repo.countByUserIdAndCreatedAtAfter(USER, NOW.minusHours(24))).thenReturn(5L);
        assertThrows(TooManyRequestsException.class, () -> service.checkResendAllowed(USER));
    }

    @Test
    void resendAllowedAfterAMinuteAndUnderDailyLimit() {
        when(repo.findTopByUserIdOrderByCreatedAtDesc(USER)).thenReturn(Optional.of(createdAt(NOW.minusMinutes(2))));
        when(repo.countByUserIdAndCreatedAtAfter(USER, NOW.minusHours(24))).thenReturn(4L);
        assertDoesNotThrow(() -> service.checkResendAllowed(USER));
    }
}

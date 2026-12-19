package com.shiporbit.backend.service;

import com.shiporbit.backend.entity.RefreshTokenEntity;
import com.shiporbit.backend.exception.UnauthorizedException;
import com.shiporbit.backend.repository.RefreshTokenRepository;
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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RefreshTokenServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-19T10:00:00Z"), ZoneId.of("UTC"));
    private static final LocalDateTime NOW = LocalDateTime.now(CLOCK);
    private static final UUID USER = UUID.randomUUID();

    private final RefreshTokenRepository repo = mock(RefreshTokenRepository.class);
    private final RefreshTokenService service = new RefreshTokenService(repo, Duration.ofDays(7), CLOCK);

    private static RefreshTokenEntity token(LocalDateTime expiresAt, LocalDateTime revokedAt) {
        RefreshTokenEntity e = new RefreshTokenEntity();
        e.setUserId(USER);
        e.setExpiresAt(expiresAt);
        e.setRevokedAt(revokedAt);
        return e;
    }

    @Test
    void issueStoresOnlyTheHashWithSevenDayExpiry() {
        String raw = service.issue(USER);
        ArgumentCaptor<RefreshTokenEntity> saved = ArgumentCaptor.forClass(RefreshTokenEntity.class);
        verify(repo).save(saved.capture());
        assertEquals(RefreshTokenService.hash(raw), saved.getValue().getTokenHash());
        assertNotEquals(raw, saved.getValue().getTokenHash());
        assertEquals(64, saved.getValue().getTokenHash().length());
        assertEquals(NOW.plusDays(7), saved.getValue().getExpiresAt());
        assertEquals(USER, saved.getValue().getUserId());
    }

    @Test
    void validTokenIsRevokedAndReplaced() {
        RefreshTokenEntity current = token(NOW.plusDays(3), null);
        when(repo.findByTokenHash(RefreshTokenService.hash("old"))).thenReturn(Optional.of(current));
        RefreshTokenService.Rotation r = service.rotate("old");
        assertEquals(USER, r.userId());
        assertNotNull(r.refreshToken());
        assertNotEquals("old", r.refreshToken());
        assertEquals(NOW, current.getRevokedAt());
    }

    @Test
    void reusedTokenRevokesAllOfTheUsersTokens() {
        when(repo.findByTokenHash(RefreshTokenService.hash("used"))).thenReturn(Optional.of(token(NOW.plusDays(3), NOW.minusHours(1))));
        assertThrows(UnauthorizedException.class, () -> service.rotate("used"));
        verify(repo).revokeAllForUser(eq(USER), eq(NOW));
    }

    @Test
    void expiredOrUnknownTokenIsRejected() {
        when(repo.findByTokenHash(RefreshTokenService.hash("expired"))).thenReturn(Optional.of(token(NOW.minusSeconds(1), null)));
        assertThrows(UnauthorizedException.class, () -> service.rotate("expired"));
        when(repo.findByTokenHash(any())).thenReturn(Optional.empty());
        assertThrows(UnauthorizedException.class, () -> service.rotate("unknown"));
        verify(repo, never()).revokeAllForUser(any(), any());
    }

    @Test
    void logoutRevokesOnlyTheOwnersActiveToken() {
        RefreshTokenEntity mine = token(NOW.plusDays(1), null);
        when(repo.findByTokenHash(RefreshTokenService.hash("mine"))).thenReturn(Optional.of(mine));
        service.revoke("mine", UUID.randomUUID());          // someone else's user id -> ignored
        assertNull(mine.getRevokedAt());
        service.revoke("mine", USER);
        assertEquals(NOW, mine.getRevokedAt());
    }
}

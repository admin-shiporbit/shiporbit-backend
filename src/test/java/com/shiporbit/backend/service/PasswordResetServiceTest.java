package com.shiporbit.backend.service;

import com.shiporbit.backend.entity.PasswordResetTokenEntity;
import com.shiporbit.backend.entity.UserStatus;
import com.shiporbit.backend.entity.Users;
import com.shiporbit.backend.event.PasswordResetRequestedEvent;
import com.shiporbit.backend.exception.InvalidResetTokenException;
import com.shiporbit.backend.repository.PasswordResetTokenRepository;
import com.shiporbit.backend.repository.RefreshTokenRepository;
import com.shiporbit.backend.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PasswordResetServiceTest {

    private final UserRepository users = mock(UserRepository.class);
    private final PasswordResetTokenRepository tokens = mock(PasswordResetTokenRepository.class);
    private final PasswordResetTokenService tokenService = mock(PasswordResetTokenService.class);
    private final RefreshTokenRepository refreshTokens = mock(RefreshTokenRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);

    private final PasswordResetService service =
            new PasswordResetService(users, tokens, tokenService, refreshTokens, encoder, events);

    private static Users user(UserStatus status) {
        Users u = new Users();
        u.setId(UUID.randomUUID());
        u.setEmail("saurabh@example.com");
        u.setFullName("Saurabh");
        u.setStatus(status);
        u.setFailedLoginAttempts(3);
        u.setLockedUntil(LocalDateTime.now().plusMinutes(10));
        return u;
    }

    // ---- forgot password ----

    @Test
    void forgotSendsLinkToActiveUser() {
        Users u = user(UserStatus.ACTIVE);
        when(users.findByEmailIgnoreCase("saurabh@example.com")).thenReturn(Optional.of(u));
        when(tokenService.isAllowed(u.getId())).thenReturn(true);
        UUID tokenId = UUID.randomUUID();
        when(tokenService.create(u.getId())).thenReturn(new PasswordResetTokenService.IssuedToken(tokenId, "raw"));

        service.forgotPassword(" Saurabh@Example.com ");

        verify(tokens).markAllUsedForUser(eq(u.getId()), any());
        ArgumentCaptor<PasswordResetRequestedEvent> event = ArgumentCaptor.forClass(PasswordResetRequestedEvent.class);
        verify(events).publishEvent(event.capture());
        assertEquals("raw", event.getValue().resetToken());
        assertEquals(tokenId, event.getValue().tokenId());
    }

    @Test
    void forgotUnknownEmailDoesNothing() {
        when(users.findByEmailIgnoreCase(anyString())).thenReturn(Optional.empty());
        service.forgotPassword("nobody@example.com");
        verify(tokenService, never()).create(any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void forgotLockedUserDoesNothing() {
        when(users.findByEmailIgnoreCase(anyString())).thenReturn(Optional.of(user(UserStatus.LOCKED)));
        service.forgotPassword("saurabh@example.com");
        verify(events, never()).publishEvent(any());
    }

    @Test
    void forgotRateLimitedIsSilent() {
        Users u = user(UserStatus.ACTIVE);
        when(users.findByEmailIgnoreCase(anyString())).thenReturn(Optional.of(u));
        when(tokenService.isAllowed(u.getId())).thenReturn(false);
        service.forgotPassword("saurabh@example.com");   // no exception
        verify(tokenService, never()).create(any());
        verify(events, never()).publishEvent(any());
    }

    // ---- reset password ----

    private Users validToken(UserStatus status) {
        Users u = user(status);
        PasswordResetTokenEntity row = new PasswordResetTokenEntity();
        row.setUserId(u.getId());
        when(tokens.markUsed(eq(RefreshTokenService.hash("tok")), any())).thenReturn(1);
        when(tokens.findByTokenHash(RefreshTokenService.hash("tok"))).thenReturn(Optional.of(row));
        when(users.findById(u.getId())).thenReturn(Optional.of(u));
        when(encoder.encode("NewPassw0rd!")).thenReturn("new-hash");
        return u;
    }

    @Test
    void resetChangesPasswordClearsLockAndRevokesRefreshTokens() {
        Users u = validToken(UserStatus.ACTIVE);

        service.resetPassword("tok", "NewPassw0rd!");

        assertEquals("new-hash", u.getPasswordHash());
        assertEquals(0, u.getFailedLoginAttempts());
        assertNull(u.getLockedUntil());
        verify(users).save(u);
        verify(tokens).markAllUsedForUser(eq(u.getId()), any());
        verify(refreshTokens).revokeAllForUser(eq(u.getId()), any());
    }

    @Test
    void resetActivatesPendingUser() {
        Users u = validToken(UserStatus.PENDING_VERIFICATION);
        service.resetPassword("tok", "NewPassw0rd!");
        assertEquals(UserStatus.ACTIVE, u.getStatus());
    }

    @Test
    void resetWithUsedOrExpiredTokenIs400() {
        when(tokens.markUsed(anyString(), any())).thenReturn(0);
        assertThrows(InvalidResetTokenException.class, () -> service.resetPassword("tok", "NewPassw0rd!"));
        verify(users, never()).save(any());
        verify(refreshTokens, never()).revokeAllForUser(any(), any());
    }

    @Test
    void resetForLockedUserIs400() {
        validToken(UserStatus.LOCKED);
        assertThrows(InvalidResetTokenException.class, () -> service.resetPassword("tok", "NewPassw0rd!"));
        verify(users, never()).save(any());
    }

    @Test
    void resetWithBlankTokenIs400() {
        assertThrows(InvalidResetTokenException.class, () -> service.resetPassword(" ", "NewPassw0rd!"));
    }
}

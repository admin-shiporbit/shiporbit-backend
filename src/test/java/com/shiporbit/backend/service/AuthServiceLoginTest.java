package com.shiporbit.backend.service;

import com.shiporbit.backend.dto.JwtService;
import com.shiporbit.backend.jwt.AuthResponse;
import com.shiporbit.backend.jwt.LoginRequest;
import com.shiporbit.backend.repository.EmailVerificationTokenRepository;
import com.shiporbit.backend.repository.RoleRepository;
import com.shiporbit.backend.repository.UserRepository;
import com.shiporbit.backend.security.DatabaseUserDetailsService;
import com.shiporbit.backend.security.ShipOrbitUserPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** TECH-7 (unit): login issues tokens and drives the lockout counter. */
class AuthServiceLoginTest {

    private final AuthenticationManager authManager = mock(AuthenticationManager.class);
    private final JwtService jwt = mock(JwtService.class);
    private final RefreshTokenService refresh = mock(RefreshTokenService.class);
    private final LoginAttemptService attempts = mock(LoginAttemptService.class);

    private final AuthServiceImpl service = new AuthServiceImpl(mock(UserRepository.class), mock(PasswordEncoder.class),
            mock(RoleRepository.class), authManager, jwt, refresh, mock(DatabaseUserDetailsService.class),
            mock(EmailVerificationTokenService.class), mock(ApplicationEventPublisher.class),
            mock(EmailVerificationTokenRepository.class), attempts);

    private static final LoginRequest REQUEST = new LoginRequest(" Saurabh@Example.com ", "Passw0rd!");

    @Test
    void successIssuesBothTokensAndResetsCounter() {
        UUID userId = UUID.randomUUID();
        ShipOrbitUserPrincipal principal = new ShipOrbitUserPrincipal(userId, "saurabh@example.com", "hash", true, true, List.of());
        when(authManager.authenticate(any())).thenReturn(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
        when(jwt.generateToken(principal)).thenReturn("access");
        when(jwt.getExpiration()).thenReturn(900_000L);
        when(refresh.issue(userId)).thenReturn("refresh");
        when(refresh.lifetimeSeconds()).thenReturn(604_800L);

        AuthResponse response = service.login(REQUEST);

        assertEquals("access", response.accessToken());
        assertEquals("refresh", response.refreshToken());
        assertEquals(900, response.expiresIn());
        verify(attempts).onSuccess(userId);
        verify(attempts, never()).onFailure(any());
    }

    @Test
    void wrongPasswordIsCountedAndStillGeneric() {
        when(authManager.authenticate(any())).thenThrow(new BadCredentialsException("bad"));
        assertThrows(BadCredentialsException.class, () -> service.login(REQUEST));
        verify(attempts).onFailure("saurabh@example.com");   // normalised email
        verify(refresh, never()).issue(any());
    }

    @Test
    void lockedAccountIsNotCountedAgain() {
        when(authManager.authenticate(any())).thenThrow(new LockedException("locked"));
        assertThrows(LockedException.class, () -> service.login(REQUEST));
        verify(attempts, never()).onFailure(any());
        verify(attempts, never()).onSuccess(any());
    }

    @Test
    void unverifiedAccountIsRejectedWithoutTokens() {
        when(authManager.authenticate(any())).thenThrow(new DisabledException("pending"));
        assertThrows(DisabledException.class, () -> service.login(REQUEST));
        verify(refresh, never()).issue(any());
        verify(attempts, never()).onFailure(any());
    }
}

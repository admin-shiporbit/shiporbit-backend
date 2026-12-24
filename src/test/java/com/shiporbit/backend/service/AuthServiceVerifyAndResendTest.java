package com.shiporbit.backend.service;

import com.shiporbit.backend.dto.JwtService;
import com.shiporbit.backend.entity.EmailVerificationTokenEntity;
import com.shiporbit.backend.entity.UserStatus;
import com.shiporbit.backend.entity.Users;
import com.shiporbit.backend.event.UserRegisteredEvent;
import com.shiporbit.backend.exception.InvalidVerificationTokenException;
import com.shiporbit.backend.exception.TooManyRequestsException;
import com.shiporbit.backend.repository.EmailVerificationTokenRepository;
import com.shiporbit.backend.repository.RoleRepository;
import com.shiporbit.backend.repository.UserRepository;
import com.shiporbit.backend.security.DatabaseUserDetailsService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** TECH-6 (unit): verifyEmail and resendVerification in AuthServiceImpl. */
class AuthServiceVerifyAndResendTest {

    private final UserRepository users = mock(UserRepository.class);
    private final EmailVerificationTokenRepository tokenRepo = mock(EmailVerificationTokenRepository.class);
    private final EmailVerificationTokenService tokenService = mock(EmailVerificationTokenService.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);

    private final AuthServiceImpl service = new AuthServiceImpl(users, mock(PasswordEncoder.class),
            mock(RoleRepository.class), mock(AuthenticationManager.class), mock(JwtService.class),
            mock(RefreshTokenService.class), mock(DatabaseUserDetailsService.class), tokenService, events,
            tokenRepo, mock(LoginAttemptService.class));

    private static Users user(UserStatus status) {
        Users u = new Users();
        u.setId(UUID.randomUUID());
        u.setEmail("saurabh@example.com");
        u.setFullName("Saurabh");
        u.setStatus(status);
        return u;
    }

    private Users validToken(UserStatus status) {
        Users u = user(status);
        EmailVerificationTokenEntity row = new EmailVerificationTokenEntity();
        row.setUserId(u.getId());
        String hash = RefreshTokenService.hash("tok");
        when(tokenRepo.markUsed(eq(hash), any())).thenReturn(1);
        when(tokenRepo.findByTokenHash(hash)).thenReturn(Optional.of(row));
        when(users.findById(u.getId())).thenReturn(Optional.of(u));
        return u;
    }

    // ---- verify ----

    @Test
    void verifyActivatesPendingUserAndInvalidatesOtherLinks() {
        Users u = validToken(UserStatus.PENDING_VERIFICATION);
        service.verifyEmail("tok");
        assertEquals(UserStatus.ACTIVE, u.getStatus());
        assertNotNull(u.getEmailVerifiedAt());
        verify(users).save(u);
        verify(tokenRepo).markAllUsedForUser(eq(u.getId()), any());
    }

    @Test
    void verifyAlreadyActiveUserIsOkAndUnchanged() {
        Users u = validToken(UserStatus.ACTIVE);
        service.verifyEmail("tok");
        assertEquals(UserStatus.ACTIVE, u.getStatus());
        verify(users, never()).save(any());
    }

    @Test
    void verifyLockedUserStaysLocked() {
        Users u = validToken(UserStatus.LOCKED);
        service.verifyEmail("tok");
        assertEquals(UserStatus.LOCKED, u.getStatus());
        verify(users, never()).save(any());
    }

    @Test
    void verifyUsedExpiredOrUnknownTokenIs400() {
        when(tokenRepo.markUsed(anyString(), any())).thenReturn(0);
        assertThrows(InvalidVerificationTokenException.class, () -> service.verifyEmail("tok"));
        verify(users, never()).save(any());
    }

    @Test
    void verifyBlankTokenIs400() {
        assertThrows(InvalidVerificationTokenException.class, () -> service.verifyEmail(" "));
        assertThrows(InvalidVerificationTokenException.class, () -> service.verifyEmail(null));
    }

    // ---- resend ----

    @Test
    void resendSendsNewLinkToPendingUser() {
        Users u = user(UserStatus.PENDING_VERIFICATION);
        when(users.findByEmailIgnoreCase("saurabh@example.com")).thenReturn(Optional.of(u));
        UUID tokenId = UUID.randomUUID();
        when(tokenService.create(u.getId())).thenReturn(new EmailVerificationTokenService.IssuedToken(tokenId, "raw"));

        service.resendVerification(" Saurabh@Example.com ");

        verify(tokenService).checkResendAllowed(u.getId());
        verify(tokenRepo).markAllUsedForUser(eq(u.getId()), any());
        ArgumentCaptor<UserRegisteredEvent> event = ArgumentCaptor.forClass(UserRegisteredEvent.class);
        verify(events).publishEvent(event.capture());
        assertEquals("raw", event.getValue().verificationToken());
        assertEquals(tokenId, event.getValue().tokenId());
    }

    @Test
    void resendUnknownOrActiveUserDoesNothing() {
        when(users.findByEmailIgnoreCase("nobody@example.com")).thenReturn(Optional.empty());
        service.resendVerification("nobody@example.com");
        when(users.findByEmailIgnoreCase("saurabh@example.com")).thenReturn(Optional.of(user(UserStatus.ACTIVE)));
        service.resendVerification("saurabh@example.com");
        verify(tokenService, never()).create(any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void resendRateLimitedKeepsCurrentLinkValid() {
        Users u = user(UserStatus.PENDING_VERIFICATION);
        when(users.findByEmailIgnoreCase(anyString())).thenReturn(Optional.of(u));
        doThrow(new TooManyRequestsException("wait")).when(tokenService).checkResendAllowed(u.getId());
        assertThrows(TooManyRequestsException.class, () -> service.resendVerification("saurabh@example.com"));
        verify(tokenRepo, never()).markAllUsedForUser(any(), any());   // old link still works
        verify(events, never()).publishEvent(any());
    }
}

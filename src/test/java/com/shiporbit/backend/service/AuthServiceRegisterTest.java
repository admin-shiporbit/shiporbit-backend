package com.shiporbit.backend.service;

import com.shiporbit.backend.dto.JwtService;
import com.shiporbit.backend.dto.RegisterRequest;
import com.shiporbit.backend.dto.UserResponse;
import com.shiporbit.backend.entity.Role;
import com.shiporbit.backend.entity.UserStatus;
import com.shiporbit.backend.entity.Users;
import com.shiporbit.backend.event.UserRegisteredEvent;
import com.shiporbit.backend.exception.EmailAlreadyExistsException;
import com.shiporbit.backend.exception.MobileAlreadyExistsException;
import com.shiporbit.backend.repository.EmailVerificationTokenRepository;
import com.shiporbit.backend.repository.RoleRepository;
import com.shiporbit.backend.repository.UserRepository;
import com.shiporbit.backend.security.DatabaseUserDetailsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceRegisterTest {

    private final UserRepository users = mock(UserRepository.class);
    private final RoleRepository roles = mock(RoleRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final EmailVerificationTokenService tokens = mock(EmailVerificationTokenService.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final EmailVerificationTokenRepository emailVerificationTokenRepository = mock(EmailVerificationTokenRepository.class);
    private final LoginAttemptService loginAttemptService = mock(LoginAttemptService.class);

    private final AuthServiceImpl service = new AuthServiceImpl(users, encoder, roles,
            mock(AuthenticationManager.class), mock(JwtService.class), mock(RefreshTokenService.class),
            mock(DatabaseUserDetailsService.class), tokens, events,emailVerificationTokenRepository,loginAttemptService);

    private static final RegisterRequest REQUEST = new RegisterRequest(
            " Saurabh ", " Saurabh@Example.COM ", "+91 9876543210", " ShipOrbit ", "Passw0rd!");

    @BeforeEach
    void setUp() {
        Role seller = mock(Role.class);
        when(seller.getRole()).thenReturn("SELLER");
        when(roles.findByRole("SELLER")).thenReturn(Optional.of(seller));
        when(encoder.encode("Passw0rd!")).thenReturn("hashed");
        when(users.saveAndFlush(any(Users.class))).thenAnswer(inv -> {
            Users u = inv.getArgument(0);
            u.setId(UUID.randomUUID());
            return u;
        });
        when(tokens.create(any())).thenReturn(new EmailVerificationTokenService.IssuedToken(UUID.randomUUID(), "raw-token"));
    }

    @Test
    void savesPendingUserAndPublishesEvent() {
        UserResponse response = service.register(REQUEST);

        ArgumentCaptor<Users> saved = ArgumentCaptor.forClass(Users.class);
        verify(users).saveAndFlush(saved.capture());
        Users u = saved.getValue();
        assertEquals("saurabh@example.com", u.getEmail());
        assertEquals("9876543210", u.getMobile());
        assertEquals("Saurabh", u.getFullName());
        assertEquals("ShipOrbit", u.getCompanyName());
        assertEquals("hashed", u.getPasswordHash());
        assertEquals(UserStatus.PENDING_VERIFICATION, u.getStatus());

        assertEquals("PENDING_VERIFICATION", response.status());
        assertEquals("SELLER", response.role());

        ArgumentCaptor<UserRegisteredEvent> event = ArgumentCaptor.forClass(UserRegisteredEvent.class);
        verify(events).publishEvent(event.capture());
        assertEquals(u.getId(), event.getValue().userId());
        assertEquals("raw-token", event.getValue().verificationToken());
    }

    @Test
    void duplicateEmailIs409() {
        when(users.existsByEmailIgnoreCase("saurabh@example.com")).thenReturn(true);
        assertThrows(EmailAlreadyExistsException.class, () -> service.register(REQUEST));
        verify(users, never()).saveAndFlush(any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void duplicateMobileIs409() {
        when(users.existsByMobile("9876543210")).thenReturn(true);
        assertThrows(MobileAlreadyExistsException.class, () -> service.register(REQUEST));
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void raceOnUniqueIndexIs409() {
        when(users.saveAndFlush(any(Users.class))).thenThrow(new DataIntegrityViolationException("dup",
                new SQLException("duplicate key value violates unique constraint \"so_uq_users_mobile\"")));
        assertThrows(MobileAlreadyExistsException.class, () -> service.register(REQUEST));
        verify(events, never()).publishEvent(any());
    }
}

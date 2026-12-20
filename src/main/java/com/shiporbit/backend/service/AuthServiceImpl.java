package com.shiporbit.backend.service;

import com.shiporbit.backend.dto.RegisterRequest;
import com.shiporbit.backend.dto.SignUpRequest;
import com.shiporbit.backend.entity.EmailVerificationTokenEntity;
import com.shiporbit.backend.event.UserRegisteredEvent;
import com.shiporbit.backend.exception.InvalidVerificationTokenException;
import com.shiporbit.backend.exception.MobileAlreadyExistsException;
import com.shiporbit.backend.repository.EmailVerificationTokenRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import com.shiporbit.backend.entity.UserStatus;
import com.shiporbit.backend.logging.Flow;
import com.shiporbit.backend.logging.Mask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.shiporbit.backend.dto.UserResponse;
import com.shiporbit.backend.entity.Role;
import com.shiporbit.backend.entity.Users;
import com.shiporbit.backend.exception.EmailAlreadyExistsException;
import com.shiporbit.backend.dto.JwtService;
import com.shiporbit.backend.jwt.AuthResponse;
import com.shiporbit.backend.jwt.LoginRequest;
import com.shiporbit.backend.jwt.RefreshRequest;
import com.shiporbit.backend.exception.UnauthorizedException;
import com.shiporbit.backend.security.DatabaseUserDetailsService;
import com.shiporbit.backend.repository.RoleRepository;
import com.shiporbit.backend.repository.UserRepository;
import jakarta.transaction.Transactional;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import com.shiporbit.backend.security.ShipOrbitUserPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthServiceImpl implements AuthService {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuthServiceImpl.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final RoleRepository roleRepository;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;
    private final DatabaseUserDetailsService userDetailsService;
    private final EmailVerificationTokenService emailVerificationTokenService;
    private final EmailVerificationTokenRepository emailVerificationTokenRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final LoginAttemptService loginAttemptService;

    public AuthServiceImpl(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            RoleRepository roleRepository,
            AuthenticationManager authenticationManager,
            JwtService jwtService,
            RefreshTokenService refreshTokenService,
            DatabaseUserDetailsService userDetailsService,
            EmailVerificationTokenService emailVerificationTokenService,
            ApplicationEventPublisher eventPublisher,
            EmailVerificationTokenRepository emailVerificationTokenRepository,
            LoginAttemptService loginAttemptService
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.roleRepository = roleRepository;
        this.authenticationManager = authenticationManager;
        this.jwtService = jwtService;
        this.refreshTokenService = refreshTokenService;
        this.userDetailsService = userDetailsService;
        this.emailVerificationTokenService = emailVerificationTokenService;
        this.eventPublisher = eventPublisher;
        this.emailVerificationTokenRepository = emailVerificationTokenRepository;
        this.loginAttemptService = loginAttemptService;
    }

    @Override
    @Transactional
    public UserResponse signup(SignUpRequest request) {


        String email = request.email().trim().toLowerCase(Locale.ROOT);
        Flow.step(LOGGER, "Signup: checking email {}", Mask.email(email));

        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new EmailAlreadyExistsException("Email "+email+ " is already registered with other user");
        }

//        String requestedRole = request.role()
//                .trim()
//                .toUpperCase(Locale.ROOT);

        String requestedRole = "SELLER";

        Role role = roleRepository.findByRole(requestedRole)
                .orElseThrow(
                        () -> new IllegalArgumentException("Invalid Role found" + requestedRole));

        Users user = new Users();
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        user.setFullName(request.fullName().trim());

        Users savedUser = userRepository.save(user);
        Flow.step(LOGGER, "Signup: user saved id={} role={}", savedUser.getId(), requestedRole);
        return new UserResponse(
                savedUser.getId()
                , savedUser.getEmail()
                , savedUser.getFullName()
                , savedUser.getRole().getRole()
                ,savedUser.getStatus().name());
    }

    /**
     * TECH-5 registration, one transaction:
     * normalise -> duplicate email/mobile (409) -> save user PENDING_VERIFICATION -> verification token
     * -> publish UserRegisteredEvent (email is sent by RegistrationEmailListener only after commit).
     */
    @Override
    @Transactional
    public UserResponse register(RegisterRequest request) {
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        String mobile = request.normalizedMobile();
        Flow.step(LOGGER, "Register: checking email {} and mobile", Mask.email(email));

        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new EmailAlreadyExistsException("Email " + email + " is already registered");
        }
        if (userRepository.existsByMobile(mobile)) {
            throw new MobileAlreadyExistsException("Mobile number is already registered");
        }

        Role role = roleRepository.findByRole("SELLER")
                .orElseThrow(() -> new IllegalStateException("Role SELLER missing in SO_ROLES"));

        Users user = new Users();
        user.setEmail(email);
        user.setMobile(mobile);
        user.setFullName(request.name().trim());
        user.setCompanyName(request.companyName().trim());
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setRole(role);
        user.setStatus(UserStatus.PENDING_VERIFICATION);

        Users saved;
        try {
            // flush now so a unique-index violation (two requests racing) surfaces here as 409, not as a 500 at commit
            saved = userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw duplicate(e, email);
        }

        EmailVerificationTokenService.IssuedToken issued = emailVerificationTokenService.create(saved.getId());
        eventPublisher.publishEvent(new UserRegisteredEvent(saved.getId(), email, saved.getFullName(),
                issued.rawToken(), issued.id()));
        Flow.step(LOGGER, "Register: user saved id={} status={}, verification email queued", saved.getId(), saved.getStatus());

        return new UserResponse(saved.getId(), saved.getEmail(), saved.getFullName(),
                role.getRole(), saved.getStatus().name());
    }

    @Override
    @Transactional
    public void verifyEmail(String token) {
        // 1. nothing sent
        if (token == null || token.isBlank()) {
            throw new InvalidVerificationTokenException("Verification token is missing");
        }

        // 2. fingerprint of the token + current time
        String hash = RefreshTokenService.hash(token);
        LocalDateTime now = LocalDateTime.now();

        // 3. mark it used; 0 rows = wrong / already used / expired
        if (emailVerificationTokenRepository.markUsed(hash, now) == 0) {
            throw new InvalidVerificationTokenException("Verification link is invalid or expired");
        }

        // 4. which user does this token belong to?
        EmailVerificationTokenEntity row = emailVerificationTokenRepository.findByTokenHash(hash)
                .orElseThrow(() -> new InvalidVerificationTokenException("Verification link is invalid or expired"));
        UUID userId = row.getUserId();

        // 5. load the user
        Users user = userRepository.findById(userId)
                .orElseThrow(() -> new InvalidVerificationTokenException("User no longer exists"));

        // 6. activate only if still pending
        if (user.getStatus() == UserStatus.PENDING_VERIFICATION) {
            user.setStatus(UserStatus.ACTIVE);
            user.setEmailVerifiedAt(now);
            userRepository.save(user);
        }

        // 7. old links for this user stop working
        emailVerificationTokenRepository.markAllUsedForUser(userId, now);

        // 8. log (never the token)
        Flow.step(LOGGER, "Verify email: user {} status {}", userId, user.getStatus());
    }
    /** Maps a unique-index violation on SO_USERS to the matching 409. */
    private RuntimeException duplicate(DataIntegrityViolationException e, String email) {
        String detail = String.valueOf(e.getMostSpecificCause().getMessage()).toUpperCase(Locale.ROOT);
        if (detail.contains("SO_UQ_USERS_MOBILE")) {
            return new MobileAlreadyExistsException("Mobile number is already registered");
        }
        if (detail.contains("SO_UQ_USERS_EMAIL")) {
            return new EmailAlreadyExistsException("Email " + email + " is already registered");
        }
        return e;
    }

    @Override
    public AuthResponse login(LoginRequest request) {
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        Flow.step(LOGGER, "Login: authenticating {}", Mask.email(email));
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(email, request.password()));
        } catch (BadCredentialsException e) {
            // wrong password (or unknown email - Spring reports both the same way): count it, may lock the account
            loginAttemptService.onFailure(email);
            Flow.step(LOGGER, "Login: bad credentials for {}", Mask.email(email));
            throw e;   // still the generic 401
        } catch (LockedException e) {
            Flow.step(LOGGER, "Login: account locked {}", Mask.email(email));
            throw e;   // generic 401, attempt not counted
        }

        ShipOrbitUserPrincipal userDetails =
                (ShipOrbitUserPrincipal) authentication.getPrincipal();
        loginAttemptService.onSuccess(userDetails.userId());
        String accessToken = jwtService.generateToken(userDetails);
        String refreshToken = refreshTokenService.issue(userDetails.userId());
        Flow.step(LOGGER, "Login: success for user {} - JWT issued, expires in {} s; refresh token issued", userDetails.userId(),
                jwtService.getExpiration() / 1000);

        return tokens(accessToken, refreshToken);
    }

    @Override
    public AuthResponse refresh(RefreshRequest request) {
        RefreshTokenService.Rotation rotation = refreshTokenService.rotate(request.refreshToken());
        // Re-read the user: a LOCKED (or deleted) user gets no new access token.
        Users user = userRepository.findById(rotation.userId())
                .orElseThrow(() -> new UnauthorizedException("User no longer exists"));
        ShipOrbitUserPrincipal principal =
                (ShipOrbitUserPrincipal) userDetailsService.loadUserByUsername(user.getEmail());
        if (!principal.isEnabled()) {
            refreshTokenService.revoke(rotation.refreshToken(), rotation.userId());
            throw new UnauthorizedException("User is not active");
        }
        Flow.step(LOGGER, "Refresh: new tokens for user {}", rotation.userId());
        return tokens(jwtService.generateToken(principal), rotation.refreshToken());
    }

    @Override
    public void logout(UUID userId, RefreshRequest request) {
        if (request != null && request.refreshToken() != null && !request.refreshToken().isBlank()) {
            refreshTokenService.revoke(request.refreshToken(), userId);
        }
    }

    private AuthResponse tokens(String accessToken, String refreshToken) {
        return new AuthResponse(accessToken, "Bearer", jwtService.getExpiration() / 1000,
                refreshToken, refreshTokenService.lifetimeSeconds());
    }
    @Override
    @Transactional
    public void resendVerification(String email) {
        String normalized = email.trim().toLowerCase(Locale.ROOT);

        // 1. send only to an existing, still-unverified user; otherwise do nothing silently
        Optional<Users> found = userRepository.findByEmailIgnoreCase(normalized);
        if (found.isEmpty() || found.get().getStatus() != UserStatus.PENDING_VERIFICATION) {
            Flow.step(LOGGER, "Resend verification: nothing to send for {}", Mask.email(normalized));
            return;
        }
        Users user = found.get();

        // 2. rate limit (429)
        emailVerificationTokenService.checkResendAllowed(user.getId());

        // 3. old links stop working, new token, email after commit
        emailVerificationTokenRepository.markAllUsedForUser(user.getId(), LocalDateTime.now());
        EmailVerificationTokenService.IssuedToken issued = emailVerificationTokenService.create(user.getId());
        eventPublisher.publishEvent(new UserRegisteredEvent(user.getId(), user.getEmail(), user.getFullName(),
                issued.rawToken(), issued.id()));

        Flow.step(LOGGER, "Resend verification: new link queued for user {}", user.getId());
    }
}

package com.shiporbit.backend.service;

import com.shiporbit.backend.dto.SignUpRequest;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import com.shiporbit.backend.security.ShipOrbitUserPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Locale;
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

    public AuthServiceImpl(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            RoleRepository roleRepository,
            AuthenticationManager authenticationManager,
            JwtService jwtService,
            RefreshTokenService refreshTokenService,
            DatabaseUserDetailsService userDetailsService
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.roleRepository = roleRepository;
        this.authenticationManager = authenticationManager;
        this.jwtService = jwtService;
        this.refreshTokenService = refreshTokenService;
        this.userDetailsService = userDetailsService;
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

    @Override
    public AuthResponse login(LoginRequest request) {
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        Flow.step(LOGGER, "Login: authenticating {}", Mask.email(email));
        Authentication authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(email, request.password())
        );

        ShipOrbitUserPrincipal userDetails =
                (ShipOrbitUserPrincipal) authentication.getPrincipal();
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
}

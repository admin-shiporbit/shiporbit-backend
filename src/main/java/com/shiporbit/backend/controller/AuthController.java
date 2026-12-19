package com.shiporbit.backend.controller;


import com.shiporbit.backend.dto.SignUpRequest;
import com.shiporbit.backend.dto.UserResponse;
import com.shiporbit.backend.exception.UnauthorizedException;
import com.shiporbit.backend.jwt.AuthResponse;
import com.shiporbit.backend.jwt.LoginRequest;
import com.shiporbit.backend.jwt.RefreshRequest;
import com.shiporbit.backend.service.AuthService;
import com.shiporbit.backend.security.ShipOrbitUserPrincipal;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    @Autowired
    private AuthService authService;

    @PostMapping("/signup")
    public UserResponse signup(@Valid @RequestBody SignUpRequest request) {
        return authService.signup(request);
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    /** Public (no access token needed): exchanges a refresh token for a new access + refresh token. */
    @PostMapping("/refresh")
    public AuthResponse refresh(@Valid @RequestBody RefreshRequest request) {
        return authService.refresh(request);
    }
    @GetMapping("/me")
    public ResponseEntity<?> me(
            Authentication authentication) {

        if(authentication == null){
            throw new UnauthorizedException("No authenticated users");
        }
        ShipOrbitUserPrincipal principal =
                (ShipOrbitUserPrincipal) authentication.getPrincipal();

        return ResponseEntity.ok(Map.of(
                "userId", principal.userId().toString(),
                "email", principal.email()
        ));
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String,String>> bye(Authentication authentication,
                                                  @RequestBody(required = false) RefreshRequest request){
        String userName = authentication.getName();

        // Revoke the refresh token so it cannot mint new access tokens; the access token expires on its own.
        if (authentication.getPrincipal() instanceof ShipOrbitUserPrincipal principal) {
            authService.logout(principal.userId(), request);
        }
        SecurityContextHolder.clearContext();


        com.shiporbit.backend.logging.Flow.step(log, "Logout: user {} logged out",
                com.shiporbit.backend.logging.Mask.email(userName));

        return ResponseEntity.ok(Map.of("message","Logged out successfully", "user",userName));
    }
}

package com.shiporbit.backend.controller;


import com.shiporbit.backend.dto.ForgotPasswordRequest;
import com.shiporbit.backend.dto.RegisterRequest;
import com.shiporbit.backend.dto.ResetPasswordRequest;
import com.shiporbit.backend.dto.ResendVerificationRequest;
import com.shiporbit.backend.dto.SignUpRequest;
import com.shiporbit.backend.dto.UserResponse;
import com.shiporbit.backend.exception.UnauthorizedException;
import com.shiporbit.backend.jwt.AuthResponse;
import com.shiporbit.backend.jwt.LoginRequest;
import com.shiporbit.backend.jwt.RefreshRequest;
import com.shiporbit.backend.service.AuthService;
import com.shiporbit.backend.service.PasswordResetService;
import com.shiporbit.backend.security.ShipOrbitUserPrincipal;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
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

    @Autowired
    private PasswordResetService passwordResetService;

    /** TECH-9: always 202 with the same message, whether or not the email exists. */
    @PostMapping("/forgot-password")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        passwordResetService.forgotPassword(request.email());
        return Map.of("message", "If an account exists for this email, a password reset link has been sent.");
    }

    /** TECH-9: sets the new password; the token works once. All refresh tokens of the user are revoked. */
    @PostMapping("/reset-password")
    public Map<String, String> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        passwordResetService.resetPassword(request.token(), request.newPassword());
        return Map.of("message", "Password changed. Please log in with your new password.");
    }

    @PostMapping("/signup")
    public UserResponse signup(@Valid @RequestBody SignUpRequest request) {
        return authService.signup(request);
    }

    /** TECH-5: merchant registration. 201 with status PENDING_VERIFICATION; 409 on duplicate email/mobile. */
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse register(@Valid @RequestBody RegisterRequest request) {
        return authService.register(request);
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
    public Map<String, String> logout(@Valid @RequestBody RefreshRequest request) {
        authService.logout(request);
        return Map.of("message", "Logged out successfully");
    }

    /** TECH -6 activate the account*/
    @GetMapping("/verify")
    public Map<String, String> verify(@RequestParam("token") String token){
        authService.verifyEmail(token);
        return Map.of("message", "Email verified, You can login now!!!");
    }

    @PostMapping("verify/resend")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String,String> resendVerification(@Valid @RequestBody ResendVerificationRequest request) {
        authService.resendVerification(request.email());
        return Map.of("message","If account exists and is not verified, a new link has been sent.");

    }
}

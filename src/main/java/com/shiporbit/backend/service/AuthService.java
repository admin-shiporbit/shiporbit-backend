package com.shiporbit.backend.service;

import com.shiporbit.backend.dto.RegisterRequest;
import com.shiporbit.backend.dto.SignUpRequest;
import com.shiporbit.backend.dto.UserResponse;
import com.shiporbit.backend.jwt.AuthResponse;
import com.shiporbit.backend.jwt.LoginRequest;
import com.shiporbit.backend.jwt.RefreshRequest;

import java.util.UUID;

public interface AuthService {

    UserResponse signup(SignUpRequest request);

    /** TECH-5: creates a SELLER in PENDING_VERIFICATION and sends the verification email after commit. */
    UserResponse register(RegisterRequest request);

    AuthResponse login(LoginRequest request);

    /** New access + refresh token for a valid refresh token; the presented refresh token is revoked. */
    AuthResponse refresh(RefreshRequest request);

    /** Revokes the user's refresh token (if given); the access token simply expires. */
    void logout(UUID userId, RefreshRequest request);

    void verifyEmail(String token);

    void resendVerification(String email);
}

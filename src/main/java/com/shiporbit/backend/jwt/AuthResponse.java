package com.shiporbit.backend.jwt;

/**
 * Login / refresh answer.
 * @param expiresIn        access token lifetime in seconds (jwt.expiration)
 * @param refreshToken     opaque, single use: POST /api/v1/auth/refresh returns a new pair and revokes it
 * @param refreshExpiresIn refresh token lifetime in seconds (jwt.refresh-expiration-days)
 */
public record AuthResponse(
        String accessToken,
        String tokenType,
        long expiresIn,
        String refreshToken,
        long refreshExpiresIn
) {
}

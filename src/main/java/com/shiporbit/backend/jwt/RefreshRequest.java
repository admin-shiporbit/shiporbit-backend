package com.shiporbit.backend.jwt;

import jakarta.validation.constraints.NotBlank;

/** Body of POST /api/v1/auth/refresh and (optional) POST /api/v1/auth/logout. */
public record RefreshRequest(@NotBlank String refreshToken) {
}

package com.shiporbit.backend.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** POST /api/v1/auth/forgot-password body (TECH-9). */
public record ForgotPasswordRequest(
        @NotBlank @Email @Size(max = 140)
        String email
) {
}

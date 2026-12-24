package com.shiporbit.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** POST /api/v1/auth/reset-password body (TECH-9). Same password policy as registration. */
public record ResetPasswordRequest(
        @NotBlank
        String token,

        @NotBlank @Size(min = 8, max = 72)
        @Pattern(regexp = RegisterRequest.PASSWORD_REGEX,
                message = "must contain an upper case letter, a lower case letter, a digit and a special character")
        String newPassword
) {
    // Never log the token or the password.
    @Override
    public String toString() {
        return "ResetPasswordRequest[****]";
    }
}

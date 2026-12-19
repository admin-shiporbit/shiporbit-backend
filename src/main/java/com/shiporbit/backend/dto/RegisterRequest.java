package com.shiporbit.backend.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * POST /api/v1/auth/register (TECH-5).
 * mobile: Indian 10-digit number starting 6-9, optionally prefixed +91 / 91 / 0; stored as the 10 digits.
 * password: 8-72 chars (BCrypt limit 72) with upper case, lower case, digit and special character.
 */
public record RegisterRequest(
        @NotBlank @Size(max = 120)
        String name,

        @NotBlank @Email @Size(max = 140)
        String email,

        @NotBlank
        @Pattern(regexp = MOBILE_REGEX, message = "must be a valid 10-digit Indian mobile number")
        String mobile,

        @NotBlank @Size(max = 150)
        String companyName,

        @NotBlank @Size(min = 8, max = 72)
        @Pattern(regexp = PASSWORD_REGEX,
                message = "must contain an upper case letter, a lower case letter, a digit and a special character")
        String password
) {
    public static final String MOBILE_REGEX = "^\\s*(\\+91[\\s-]?|91[\\s-]?|0)?[6-9]\\d{9}\\s*$";
    public static final String PASSWORD_REGEX = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).*$";

    /** The 10-digit mobile number (prefix and spaces removed). Call only after validation. */
    public String normalizedMobile() {
        String digits = mobile.replaceAll("\\D", "");
        return digits.substring(digits.length() - 10);
    }

    // Never log the password.
    @Override
    public String toString() {
        return "RegisterRequest[name=" + name + ", email=" + email + ", companyName=" + companyName + "]";
    }
}

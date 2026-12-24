package com.shiporbit.backend.event;

import java.util.UUID;

/**
 * Published by PasswordResetService.forgotPassword(). Handled after commit by PasswordResetEmailListener.
 * resetToken is the raw token: never log it. tokenId makes the email idempotency key unique per link.
 */
public record PasswordResetRequestedEvent(UUID userId, String email, String name, String resetToken, UUID tokenId) {

    @Override
    public String toString() {
        return "PasswordResetRequestedEvent[userId=" + userId + "]";
    }
}

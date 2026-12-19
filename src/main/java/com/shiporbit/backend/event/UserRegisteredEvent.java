package com.shiporbit.backend.event;

import java.util.UUID;

/**
 * Published by AuthServiceImpl.register(). Handled only after the registration transaction commits
 * (RegistrationEmailListener), so no email goes out for a registration that was rolled back.
 * verificationToken is the raw token: never log it.
 */
public record UserRegisteredEvent(UUID userId, String email, String name, String verificationToken,UUID tokenId) {

    @Override
    public String toString() {
        return "UserRegisteredEvent[userId=" + userId + "]";
    }
}

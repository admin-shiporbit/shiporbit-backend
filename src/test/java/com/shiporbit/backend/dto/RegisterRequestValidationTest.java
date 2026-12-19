package com.shiporbit.backend.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegisterRequestValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private Set<String> invalidFields(RegisterRequest r) {
        return validator.validate(r).stream()
                .map(ConstraintViolation::getPropertyPath).map(Object::toString)
                .collect(java.util.stream.Collectors.toSet());
    }

    private static RegisterRequest req(String email, String mobile, String password) {
        return new RegisterRequest("Saurabh", email, mobile, "ShipOrbit", password);
    }

    @Test
    void validRequestPasses() {
        assertTrue(invalidFields(req("a@b.com", "9876543210", "Passw0rd!")).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"9876543210", "+919876543210", "+91 9876543210", "919876543210", "09876543210"})
    void acceptedMobiles(String mobile) {
        RegisterRequest r = req("a@b.com", mobile, "Passw0rd!");
        assertTrue(invalidFields(r).isEmpty());
        assertEquals("9876543210", r.normalizedMobile());
    }

    @ParameterizedTest
    @ValueSource(strings = {"5876543210", "987654321", "98765432101", "abcdefghij"})
    void rejectedMobiles(String mobile) {
        assertEquals(Set.of("mobile"), invalidFields(req("a@b.com", mobile, "Passw0rd!")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"short1!", "password1!", "PASSWORD1!", "Password!!", "Password12"})
    void rejectedPasswords(String password) {
        assertEquals(Set.of("password"), invalidFields(req("a@b.com", "9876543210", password)));
    }

    @Test
    void badEmailRejected() {
        assertEquals(Set.of("email"), invalidFields(req("not-an-email", "9876543210", "Passw0rd!")));
    }

    @Test
    void toStringHidesPassword() {
        assertTrue(!req("a@b.com", "9876543210", "Passw0rd!").toString().contains("Passw0rd!"));
    }
}

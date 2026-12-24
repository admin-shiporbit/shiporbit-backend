package com.shiporbit.backend.auth;

import com.shiporbit.backend.event.PasswordResetRequestedEvent;
import com.shiporbit.backend.event.UserRegisteredEvent;
import com.shiporbit.backend.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * TECH-16 end-to-end over real HTTP (full filter chain, Spring Security, controllers, Flyway DB):
 * register -> verify -> login -> me -> refresh (rotation + reuse detection) -> logout -> forgot -> reset -> login.
 *
 * Runs against the same Postgres as the other @SpringBootTest tests (local dev DB). Every test uses a fresh
 * it-<random>@example.com user and deletes it afterwards (tokens go with it: ON DELETE CASCADE).
 * Emails are off (notification.email.enabled=false); the raw tokens are read from the published events instead.
 * The per-IP rate limit is off here (all calls come from 127.0.0.1); it has its own unit tests.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"auth.rate-limit.enabled=false", "notification.email.enabled=false"})
class AuthFlowIntegrationTest {

    private static final String PASSWORD = "Passw0rd!";
    private static final String NEW_PASSWORD = "N3wPassw0rd!";

    /** Captures the raw tokens the backend would have emailed, keyed by email. */
    @TestConfiguration
    static class TokenCaptureConfig {
        @Bean
        TokenCapture tokenCapture() {
            return new TokenCapture();
        }
    }

    static class TokenCapture {
        final Map<String, String> verification = new ConcurrentHashMap<>();
        final Map<String, String> reset = new ConcurrentHashMap<>();

        @EventListener
        public void onRegistered(UserRegisteredEvent event) {
            verification.put(event.email(), event.verificationToken());
        }

        @EventListener
        public void onResetRequested(PasswordResetRequestedEvent event) {
            reset.put(event.email(), event.resetToken());
        }
    }

    @Value("${local.server.port}")
    private int port;
    @Autowired
    private TokenCapture tokens;
    @Autowired
    private UserRepository userRepository;

    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();
    private String email;
    private String mobile;

    record Reply(int status, Map<String, Object> body) {
        String text(String field) {
            Object value = body.get(field);
            return value == null ? null : value.toString();
        }
    }

    @BeforeEach
    void freshUser() {
        email = "it-" + UUID.randomUUID().toString().substring(0, 12) + "@example.com";
        mobile = "9" + String.format("%09d", ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    @AfterEach
    void cleanUp() {
        userRepository.findByEmailIgnoreCase(email).ifPresent(userRepository::delete);
    }

    // ---------------------------------------------------------------- tests

    @Test
    void fullAuthJourney() throws Exception {
        // register -> PENDING, cannot log in yet
        Reply registered = register(email, mobile);
        assertEquals(201, registered.status());
        assertEquals("PENDING_VERIFICATION", registered.text("status"));
        assertEquals(401, login(email, PASSWORD).status());

        // verify: works once
        String verificationToken = tokens.verification.get(email);
        assertNotNull(verificationToken, "verification token was not published");
        assertEquals(200, get("/api/v1/auth/verify?token=" + enc(verificationToken), null).status());
        Reply again = get("/api/v1/auth/verify?token=" + enc(verificationToken), null);
        assertEquals(400, again.status());
        assertEquals("SO-AUTH-005", again.text("code"));

        // login -> tokens; /me with the access token
        Reply loggedIn = login(email, PASSWORD);
        assertEquals(200, loggedIn.status());
        String access = loggedIn.text("accessToken");
        String refresh1 = loggedIn.text("refreshToken");
        Reply me = get("/api/v1/auth/me", access);
        assertEquals(200, me.status());
        assertEquals(email, me.text("email"));
        assertEquals(401, get("/api/v1/auth/me", null).status());

        // refresh rotates; reusing the old token revokes everything
        Reply refreshed = post("/api/v1/auth/refresh", Map.of("refreshToken", refresh1));
        assertEquals(200, refreshed.status());
        String refresh2 = refreshed.text("refreshToken");
        assertNotEquals(refresh1, refresh2);
        assertEquals(401, post("/api/v1/auth/refresh", Map.of("refreshToken", refresh1)).status());   // reuse
        assertEquals(401, post("/api/v1/auth/refresh", Map.of("refreshToken", refresh2)).status());   // revoked by reuse

        // logout (no access token needed) revokes the refresh token
        String refresh3 = login(email, PASSWORD).text("refreshToken");
        assertEquals(200, post("/api/v1/auth/logout", Map.of("refreshToken", refresh3)).status());
        assertEquals(401, post("/api/v1/auth/refresh", Map.of("refreshToken", refresh3)).status());

        // forgot -> reset: single use, revokes sessions, old password stops working
        String refresh4 = login(email, PASSWORD).text("refreshToken");
        assertEquals(202, post("/api/v1/auth/forgot-password", Map.of("email", email)).status());
        String resetToken = tokens.reset.get(email);
        assertNotNull(resetToken, "reset token was not published");
        assertEquals(400, post("/api/v1/auth/reset-password", Map.of("token", resetToken, "newPassword", "weak")).status());
        assertEquals(200, post("/api/v1/auth/reset-password", Map.of("token", resetToken, "newPassword", NEW_PASSWORD)).status());
        Reply reused = post("/api/v1/auth/reset-password", Map.of("token", resetToken, "newPassword", NEW_PASSWORD));
        assertEquals(400, reused.status());
        assertEquals("SO-AUTH-007", reused.text("code"));
        assertEquals(401, post("/api/v1/auth/refresh", Map.of("refreshToken", refresh4)).status());
        assertEquals(401, login(email, PASSWORD).status());
        assertEquals(200, login(email, NEW_PASSWORD).status());
    }

    @Test
    void duplicateEmailAndMobileAre409() throws Exception {
        assertEquals(201, register(email, mobile).status());
        Reply sameEmail = register(email, "8" + mobile.substring(1));
        assertEquals(409, sameEmail.status());
        assertEquals("SO-AUTH-003", sameEmail.text("code"));
        String otherEmail = "it-" + UUID.randomUUID().toString().substring(0, 12) + "@example.com";
        try {
            Reply sameMobile = register(otherEmail, mobile);
            assertEquals(409, sameMobile.status());
            assertEquals("SO-AUTH-004", sameMobile.text("code"));
        } finally {
            userRepository.findByEmailIgnoreCase(otherEmail).ifPresent(userRepository::delete);
        }
    }

    @Test
    void invalidRegistrationIs400() throws Exception {
        Reply bad = post("/api/v1/auth/register", Map.of("name", "X", "email", "not-an-email", "mobile", "123",
                "companyName", "Co", "password", "weak"));
        assertEquals(400, bad.status());
        assertEquals("SO-GEN-001", bad.text("code"));
    }

    @Test
    void fiveWrongPasswordsLockTheAccount() throws Exception {
        activeUser();
        for (int i = 0; i < 5; i++) assertEquals(401, login(email, "Wrong@123").status());
        Reply locked = login(email, PASSWORD);   // right password, but locked for 15 min
        assertEquals(401, locked.status());
        assertEquals("SO-AUTH-002", locked.text("code"));   // same generic error, nothing revealed
    }

    @Test
    void forgotPasswordForUnknownEmailLooksTheSame() throws Exception {
        Reply reply = post("/api/v1/auth/forgot-password", Map.of("email", "nobody-" + UUID.randomUUID() + "@example.com"));
        assertEquals(202, reply.status());
    }

    @Test
    void resendForUnknownEmailLooksTheSame() throws Exception {
        assertEquals(202, post("/api/v1/auth/verify/resend", Map.of("email", "nobody-" + UUID.randomUUID() + "@example.com")).status());
    }

    // ---------------------------------------------------------------- helpers

    private void activeUser() throws Exception {
        assertEquals(201, register(email, mobile).status());
        assertEquals(200, get("/api/v1/auth/verify?token=" + enc(tokens.verification.get(email)), null).status());
    }

    private Reply register(String email, String mobile) throws Exception {
        return post("/api/v1/auth/register", Map.of("name", "IT User", "email", email, "mobile", mobile,
                "companyName", "IT Company", "password", PASSWORD));
    }

    private Reply login(String email, String password) throws Exception {
        return post("/api/v1/auth/login", Map.of("email", email, "password", password));
    }

    private Reply post(String path, Map<String, String> body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        return send(request);
    }

    private Reply get(String path, String accessToken) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).GET();
        if (accessToken != null) builder.header("Authorization", "Bearer " + accessToken);
        return send(builder.build());
    }

    @SuppressWarnings("unchecked")
    private Reply send(HttpRequest request) throws Exception {
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        String text = response.body();
        Map<String, Object> body = text == null || text.isBlank() ? Map.of() : json.readValue(text, Map.class);
        return new Reply(response.statusCode(), body);
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}

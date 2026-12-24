package com.shiporbit.backend.security.ratelimit;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TECH-10 (unit): fixed-window counters per (endpoint, IP). */
class AuthRateLimiterTest {

    /** Clock the test can move forward. */
    static final class MutableClock extends Clock {
        private Instant now;
        MutableClock(Instant start) { this.now = start; }
        void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private static final AuthRateLimitProperties.Endpoint LOGIN = new AuthRateLimitProperties.Endpoint("/api/v1/auth/login", 3, 5);

    @Test
    void blocksAfterPerMinuteLimitAndReportsSecondsToNextMinute() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-24T10:00:15Z"));
        AuthRateLimiter limiter = new AuthRateLimiter(clock);
        for (int i = 0; i < 3; i++) assertTrue(limiter.check("login", "1.2.3.4", LOGIN).allowed());
        AuthRateLimiter.Decision blocked = limiter.check("login", "1.2.3.4", LOGIN);
        assertFalse(blocked.allowed());
        assertEquals(45, blocked.retryAfterSeconds());
    }

    @Test
    void newMinuteStartsFreshButHourLimitStillApplies() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-24T10:00:00Z"));
        AuthRateLimiter limiter = new AuthRateLimiter(clock);
        for (int i = 0; i < 3; i++) limiter.check("login", "1.2.3.4", LOGIN);
        clock.advance(Duration.ofMinutes(1));
        assertTrue(limiter.check("login", "1.2.3.4", LOGIN).allowed());    // 4th in the hour
        assertTrue(limiter.check("login", "1.2.3.4", LOGIN).allowed());    // 5th in the hour
        AuthRateLimiter.Decision blocked = limiter.check("login", "1.2.3.4", LOGIN);
        assertFalse(blocked.allowed());                                     // 6th in the hour
        assertEquals(3540, blocked.retryAfterSeconds());                    // until 11:00
    }

    @Test
    void ipsAndEndpointsAreCountedSeparately() {
        AuthRateLimiter limiter = new AuthRateLimiter(new MutableClock(Instant.parse("2026-12-24T10:00:00Z")));
        for (int i = 0; i < 3; i++) limiter.check("login", "1.2.3.4", LOGIN);
        assertFalse(limiter.check("login", "1.2.3.4", LOGIN).allowed());
        assertTrue(limiter.check("login", "5.6.7.8", LOGIN).allowed());
        assertTrue(limiter.check("register", "1.2.3.4", LOGIN).allowed());
    }

    @Test
    void zeroDisablesAWindow() {
        AuthRateLimiter limiter = new AuthRateLimiter(new MutableClock(Instant.parse("2026-12-24T10:00:00Z")));
        AuthRateLimitProperties.Endpoint unlimited = new AuthRateLimitProperties.Endpoint("/x", 0, 0);
        for (int i = 0; i < 100; i++) assertTrue(limiter.check("x", "1.2.3.4", unlimited).allowed());
    }
}

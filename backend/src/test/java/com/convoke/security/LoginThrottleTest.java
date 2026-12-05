package com.convoke.security;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoginThrottleTest {

    private static final int FREE_ATTEMPTS = 5;
    private static final long BASE_LOCKOUT_SECONDS = 30;
    private static final long MAX_LOCKOUT_SECONDS = 900;
    private static final long RESET_AFTER_SECONDS = 900;
    private static final int MAX_ENTRIES = 10_000;

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));

    private LoginThrottle throttle() {
        return throttle(FREE_ATTEMPTS, BASE_LOCKOUT_SECONDS, MAX_LOCKOUT_SECONDS,
                RESET_AFTER_SECONDS, MAX_ENTRIES);
    }

    private LoginThrottle throttle(int freeAttempts,
                                   long baseLockoutSeconds,
                                   long maxLockoutSeconds,
                                   long resetAfterSeconds,
                                   int maxEntries) {
        return new LoginThrottle(clock, freeAttempts, baseLockoutSeconds, maxLockoutSeconds,
                resetAfterSeconds, maxEntries);
    }

    @Test
    void firstFiveAttemptsAreAllowedAndTheSixthIsBlockedForThirtySeconds() {
        LoginThrottle throttle = throttle();

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            assertTrue(throttle.acquire("mygroup").allowed(), "attempt " + attempt + " should be allowed");
        }

        LoginThrottle.Decision decision = throttle.acquire("mygroup");
        assertFalse(decision.allowed());
        assertEquals(30, decision.retryAfterSeconds());
    }

    @Test
    void lockoutDoublesPerFailureAndIsCappedAtTheMaximum() {
        LoginThrottle throttle = throttle();

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            assertTrue(throttle.acquire("mygroup").allowed());
        }

        long currentLockSeconds = 30;
        LoginThrottle.Decision firstBlock = throttle.acquire("mygroup");
        assertEquals(currentLockSeconds, firstBlock.retryAfterSeconds());

        for (long expected : new long[]{60, 120, 240, 480, 900}) {
            clock.advance(Duration.ofSeconds(currentLockSeconds + 1));

            assertTrue(throttle.acquire("mygroup").allowed());
            LoginThrottle.Decision decision = throttle.acquire("mygroup");
            assertFalse(decision.allowed());
            assertEquals(expected, decision.retryAfterSeconds());
            currentLockSeconds = expected;
        }
    }

    @Test
    void lockLiftsAfterTheClockPassesIt() {
        LoginThrottle throttle = throttle();

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            assertTrue(throttle.acquire("mygroup").allowed());
        }
        assertFalse(throttle.acquire("mygroup").allowed());

        clock.advance(Duration.ofSeconds(31));

        assertTrue(throttle.acquire("mygroup").allowed());
    }

    @Test
    void attemptsWhileLockedDoNotExtendTheLock() {
        LoginThrottle throttle = throttle();

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            assertTrue(throttle.acquire("mygroup").allowed());
        }
        assertEquals(30, throttle.acquire("mygroup").retryAfterSeconds());

        clock.advance(Duration.ofSeconds(10));
        assertEquals(20, throttle.acquire("mygroup").retryAfterSeconds());

        clock.advance(Duration.ofSeconds(10));
        assertEquals(10, throttle.acquire("mygroup").retryAfterSeconds());

        clock.advance(Duration.ofSeconds(11));
        assertTrue(throttle.acquire("mygroup").allowed());
    }

    @Test
    void aSuccessfulLoginResetsTheFailureCounter() {
        LoginThrottle throttle = throttle();

        for (int attempt = 1; attempt <= 4; attempt++) {
            assertTrue(throttle.acquire("mygroup").allowed());
        }

        throttle.recordSuccess("mygroup");

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            assertTrue(throttle.acquire("mygroup").allowed(),
                    "attempt " + attempt + " after success should be allowed");
        }
        assertFalse(throttle.acquire("mygroup").allowed());
    }

    @Test
    void throttlingIsPerGroupAndIgnoresCaseAndWhitespace() {
        LoginThrottle throttle = throttle();

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            assertTrue(throttle.acquire("MyGroup").allowed());
        }

        assertFalse(throttle.acquire("  mygroup  ").allowed());
        assertFalse(throttle.acquire("MYGROUP").allowed());

        assertTrue(throttle.acquire("OtherGroup").allowed());
    }

    @Test
    void anIdleEntryPastTheResetWindowIsForgotten() {
        LoginThrottle throttle = throttle();

        for (int attempt = 1; attempt <= 4; attempt++) {
            assertTrue(throttle.acquire("mygroup").allowed());
        }

        clock.advance(Duration.ofSeconds(RESET_AFTER_SECONDS + 1));

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            assertTrue(throttle.acquire("mygroup").allowed(),
                    "attempt " + attempt + " after an idle reset should be allowed");
        }
    }

    @Test
    void theMapStaysBoundedWhenManyDistinctNamesAreUsed() {
        int maxEntries = 100;
        LoginThrottle throttle = throttle(FREE_ATTEMPTS, BASE_LOCKOUT_SECONDS, MAX_LOCKOUT_SECONDS,
                RESET_AFTER_SECONDS, maxEntries);

        for (int i = 0; i < maxEntries * 15; i++) {
            throttle.acquire("group-" + i);
        }

        assertTrue(throttle.entryCount() <= maxEntries,
                "entry count " + throttle.entryCount() + " should not exceed " + maxEntries);
    }

    @Test
    void concurrentAttemptsOnOneKeyAllowAtMostTheFreeAttempts() throws Exception {
        LoginThrottle throttle = throttle();
        int threads = 50;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger allowed = new AtomicInteger();

        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    if (throttle.acquire("mygroup").allowed()) {
                        allowed.incrementAndGet();
                    }
                    return null;
                }));
            }

            ready.await();
            start.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        assertEquals(FREE_ATTEMPTS, allowed.get());
    }

    @Test
    void theAllowedPathDoesNotBlockOrWait() {
        LoginThrottle throttle = throttle();

        long startedAt = System.nanoTime();
        for (int i = 0; i < 10_000; i++) {
            assertTrue(throttle.acquire("mygroup").allowed());
            throttle.recordSuccess("mygroup");
        }
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);

        assertTrue(elapsedMillis < 2_000, "allowed path took " + elapsedMillis + "ms");
        assertEquals(Instant.parse("2026-01-01T00:00:00Z"), clock.instant());
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant start) {
            this.instant = start;
        }

        private void advance(Duration duration) {
            this.instant = this.instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}

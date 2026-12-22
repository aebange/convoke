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

class AdminThrottleTest {

    private static final int FREE_ATTEMPTS = 3;
    private static final long BASE_LOCKOUT_SECONDS = 60;
    private static final long MAX_LOCKOUT_SECONDS = 3600;
    private static final long RESET_AFTER_SECONDS = 3600;
    private static final long WIDE_RESET_AFTER_SECONDS = 10_000;
    private static final int MAX_ENTRIES = 10_000;

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));

    private AdminThrottle throttle() {
        return throttle(FREE_ATTEMPTS, BASE_LOCKOUT_SECONDS, MAX_LOCKOUT_SECONDS,
                RESET_AFTER_SECONDS, MAX_ENTRIES);
    }

    private AdminThrottle throttle(int freeAttempts,
                                   long baseLockoutSeconds,
                                   long maxLockoutSeconds,
                                   long resetAfterSeconds,
                                   int maxEntries) {
        return new AdminThrottle(clock, freeAttempts, baseLockoutSeconds, maxLockoutSeconds,
                resetAfterSeconds, maxEntries);
    }

    @Test
    void firstThreeAttemptsAreAllowedAndTheFourthIsBlockedForSixtySeconds() {
        AdminThrottle throttle = throttle();

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            AdminThrottle.Decision decision = throttle.acquire(42);
            assertTrue(decision.allowed(), "attempt " + attempt + " should be allowed");
            assertEquals(0, decision.retryAfterSeconds());
        }

        AdminThrottle.Decision decision = throttle.acquire(42);
        assertFalse(decision.allowed());
        assertEquals(60, decision.retryAfterSeconds());
    }

    @Test
    void lockoutDoublesPerFailureAndIsCappedAtTheMaximum() {
        AdminThrottle throttle = throttle(FREE_ATTEMPTS, BASE_LOCKOUT_SECONDS, MAX_LOCKOUT_SECONDS,
                WIDE_RESET_AFTER_SECONDS, MAX_ENTRIES);

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            assertTrue(throttle.acquire(42).allowed());
        }

        long currentLockSeconds = 60;
        assertEquals(currentLockSeconds, throttle.acquire(42).retryAfterSeconds());

        for (long expected : new long[]{120, 240, 480, 960, 1920, 3600, 3600}) {
            clock.advance(Duration.ofSeconds(currentLockSeconds + 1));

            assertTrue(throttle.acquire(42).allowed());
            AdminThrottle.Decision decision = throttle.acquire(42);
            assertFalse(decision.allowed());
            assertEquals(expected, decision.retryAfterSeconds());
            currentLockSeconds = expected;
        }
    }

    @Test
    void lockLiftsAfterTheClockPassesIt() {
        AdminThrottle throttle = throttle();

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            assertTrue(throttle.acquire(42).allowed());
        }
        assertFalse(throttle.acquire(42).allowed());

        clock.advance(Duration.ofSeconds(60));

        assertTrue(throttle.acquire(42).allowed());
    }

    @Test
    void aSuccessfulUseResetsTheFailureCounter() {
        AdminThrottle throttle = throttle();

        for (int attempt = 1; attempt <= FREE_ATTEMPTS - 1; attempt++) {
            assertTrue(throttle.acquire(42).allowed());
        }

        throttle.recordSuccess(42);

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            assertTrue(throttle.acquire(42).allowed(),
                    "attempt " + attempt + " after success should be allowed");
        }
        assertFalse(throttle.acquire(42).allowed());
    }

    @Test
    void attemptsWhileLockedDoNotExtendTheLock() {
        AdminThrottle throttle = throttle();

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            assertTrue(throttle.acquire(42).allowed());
        }
        assertEquals(60, throttle.acquire(42).retryAfterSeconds());

        clock.advance(Duration.ofSeconds(10));
        assertEquals(50, throttle.acquire(42).retryAfterSeconds());

        clock.advance(Duration.ofSeconds(10));
        assertEquals(40, throttle.acquire(42).retryAfterSeconds());

        clock.advance(Duration.ofSeconds(40));
        assertTrue(throttle.acquire(42).allowed());
    }

    @Test
    void anIdleEntryPastTheResetWindowIsForgotten() {
        AdminThrottle throttle = throttle();

        for (int attempt = 1; attempt <= FREE_ATTEMPTS - 1; attempt++) {
            assertTrue(throttle.acquire(42).allowed());
        }

        clock.advance(Duration.ofSeconds(RESET_AFTER_SECONDS + 1));

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            assertTrue(throttle.acquire(42).allowed(),
                    "attempt " + attempt + " after an idle reset should be allowed");
        }
    }

    @Test
    void groupsAreIsolatedFromEachOther() {
        AdminThrottle throttle = throttle();

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            assertTrue(throttle.acquire(1).allowed());
        }

        assertFalse(throttle.acquire(1).allowed());
        assertTrue(throttle.acquire(2).allowed());
    }

    @Test
    void theMapStaysBoundedWhenManyDistinctGroupsAreTracked() {
        int maxEntries = 100;
        AdminThrottle throttle = throttle(FREE_ATTEMPTS, BASE_LOCKOUT_SECONDS, MAX_LOCKOUT_SECONDS,
                RESET_AFTER_SECONDS, maxEntries);

        for (int i = 0; i < maxEntries * 15; i++) {
            throttle.acquire(i);
        }

        assertTrue(throttle.entryCount() <= maxEntries,
                "entry count " + throttle.entryCount() + " should not exceed " + maxEntries);
    }

    @Test
    void concurrentAttemptsOnOneGroupAllowAtMostTheFreeAttempts() throws Exception {
        AdminThrottle throttle = throttle();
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
                    if (throttle.acquire(42).allowed()) {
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
        AdminThrottle throttle = throttle();

        long startedAt = System.nanoTime();
        for (int i = 0; i < 10_000; i++) {
            AdminThrottle.Decision decision = throttle.acquire(42);
            assertTrue(decision.allowed());
            assertEquals(0, decision.retryAfterSeconds());
            throttle.recordSuccess(42);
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

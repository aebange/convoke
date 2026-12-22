package com.convoke.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class AdminThrottle {

    private static final Logger logger = LoggerFactory.getLogger(AdminThrottle.class);

    private final Clock clock;
    private final int freeAttempts;
    private final long baseLockoutSeconds;
    private final long maxLockoutSeconds;
    private final long resetAfterMillis;
    private final int maxEntries;

    private final ConcurrentHashMap<Integer, Entry> entries = new ConcurrentHashMap<>();
    private final AtomicLong accessCounter = new AtomicLong();

    public AdminThrottle(Clock clock,
                         @Value("${convoke.auth.admin-throttle.free-attempts:3}") int freeAttempts,
                         @Value("${convoke.auth.admin-throttle.base-lockout-seconds:60}") long baseLockoutSeconds,
                         @Value("${convoke.auth.admin-throttle.max-lockout-seconds:3600}") long maxLockoutSeconds,
                         @Value("${convoke.auth.admin-throttle.reset-after-seconds:3600}") long resetAfterSeconds,
                         @Value("${convoke.auth.admin-throttle.max-entries:10000}") int maxEntries) {
        this.clock = clock;
        this.freeAttempts = freeAttempts;
        this.baseLockoutSeconds = baseLockoutSeconds;
        this.maxLockoutSeconds = maxLockoutSeconds;
        this.resetAfterMillis = resetAfterSeconds * 1000L;
        this.maxEntries = maxEntries;
    }

    public Decision acquire(int groupId) {
        long now = clock.millis();

        if (!entries.containsKey(groupId) && entries.size() >= maxEntries) {
            evictIfNeeded(now);
        }

        Decision[] decision = new Decision[1];
        entries.compute(groupId, (k, existing) -> {
            Entry entry = existing;

            if (entry == null) {
                entry = new Entry(0, now, 0L, accessCounter.incrementAndGet());
            } else if (entry.lockedUntilMillis() > now) {
                // While locked the attempt is rejected and the lock is never extended.
                decision[0] = Decision.block(ceilSeconds(entry.lockedUntilMillis() - now));
                return entry;
            } else if (now - entry.lastActivityMillis() >= resetAfterMillis) {
                entry = new Entry(0, now, 0L, accessCounter.incrementAndGet());
            }

            int failures = entry.failures() + 1;
            long lockedUntilMillis = 0L;
            if (failures >= freeAttempts) {
                lockedUntilMillis = now + lockoutSeconds(failures) * 1000L;
            }

            decision[0] = Decision.permit();
            return new Entry(failures, now, lockedUntilMillis, accessCounter.incrementAndGet());
        });

        if (!decision[0].allowed()) {
            logger.debug("Admin passphrase throttled for group {}", groupId);
        }

        return decision[0];
    }

    public void recordSuccess(int groupId) {
        entries.remove(groupId);
    }

    int entryCount() {
        return entries.size();
    }

    private long lockoutSeconds(int failures) {
        int exponent = failures - freeAttempts;
        if (exponent >= 31) {
            return maxLockoutSeconds;
        }
        long value = baseLockoutSeconds * (1L << exponent);
        return Math.min(value, maxLockoutSeconds);
    }

    private void evictIfNeeded(long now) {
        entries.entrySet().removeIf(e -> {
            Entry entry = e.getValue();
            return entry.lockedUntilMillis() <= now && now - entry.lastActivityMillis() >= resetAfterMillis;
        });

        if (entries.size() < maxEntries) {
            return;
        }

        List<Map.Entry<Integer, Entry>> snapshot = new ArrayList<>(entries.entrySet());
        snapshot.sort(Comparator
                .comparingLong((Map.Entry<Integer, Entry> e) -> e.getValue().lastActivityMillis())
                .thenComparingLong(e -> e.getValue().accessOrder()));

        int toRemove = entries.size() - maxEntries + 1;
        for (int i = 0; i < toRemove && i < snapshot.size(); i++) {
            Map.Entry<Integer, Entry> candidate = snapshot.get(i);
            entries.remove(candidate.getKey(), candidate.getValue());
        }
    }

    private static long ceilSeconds(long millis) {
        return (millis + 999L) / 1000L;
    }

    private record Entry(int failures, long lastActivityMillis, long lockedUntilMillis, long accessOrder) {
    }

    public record Decision(boolean allowed, long retryAfterSeconds) {

        public static Decision permit() {
            return new Decision(true, 0);
        }

        public static Decision block(long retryAfterSeconds) {
            return new Decision(false, retryAfterSeconds);
        }
    }
}

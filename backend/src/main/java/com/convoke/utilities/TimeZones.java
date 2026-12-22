package com.convoke.utilities;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.ZoneId;
import java.util.Set;

/**
 * Shared allowlist for IANA time zone ids. Every incoming time zone (member profiles and
 * the availability viewer zone) is validated here before use.
 */
public final class TimeZones {

    public static final int MAX_LENGTH = 64;
    private static final Set<String> VALID_TIME_ZONES = Set.copyOf(ZoneId.getAvailableZoneIds());

    private TimeZones() {
    }

    public static String validate(String rawTimeZone) {
        String timeZone = rawTimeZone != null ? rawTimeZone.trim() : "";
        if (timeZone.isEmpty() || timeZone.length() > MAX_LENGTH
                || !VALID_TIME_ZONES.contains(timeZone)
                || (!timeZone.equals("UTC") && !timeZone.contains("/"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid timezone");
        }
        return timeZone;
    }
}

package com.convoke.services;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Converts availability wall-clock times between time zones. It follows the same rules
 * as the frontend event-time helper: a nonexistent wall time (DST gap) shifts forward by
 * the gap, and an ambiguous wall time (DST overlap) takes the earlier instant.
 *
 * <p>It is pure and stateless: it performs no database access and holds no state.
 */
@Component
public class AvailabilityTimeConverter {

    private static final LocalTime END_OF_DAY = LocalTime.of(23, 59, 59);

    public record Segment(LocalDate date, LocalTime startTime, LocalTime endTime) {
    }

    /**
     * Converts a wall-clock date and time in {@code from} to the wall-clock date and time
     * at the same instant in {@code to}.
     */
    public LocalDateTime convert(LocalDate date, LocalTime time, ZoneId from, ZoneId to) {
        return resolve(date, time, from).withZoneSameInstant(to).toLocalDateTime();
    }

    /**
     * Resolves a wall-clock date and time in {@code zone} to an instant, applying the DST
     * gap and overlap rules above.
     */
    public ZonedDateTime resolve(LocalDate date, LocalTime time, ZoneId zone) {
        return ZonedDateTime.of(date, time, zone);
    }

    /**
     * Converts the wall-clock interval on {@code date} from {@code from} to {@code to} and
     * splits the result at local midnight and DST transition boundaries in {@code to}. Each
     * returned segment has a monotonic start and end on one date in {@code to}. A segment
     * that runs to the end of its day ends at 23:59:59, and an end exactly at midnight
     * belongs to the previous day rather than creating an empty next-day segment.
     */
    public List<Segment> splitAtMidnight(LocalDate date,
                                         LocalTime startTime,
                                         LocalTime endTime,
                                         ZoneId from,
                                         ZoneId to) {
        Instant startInstant = resolve(date, startTime, from).toInstant();
        Instant endInstant = resolve(date, endTime, from).toInstant();
        if (!endInstant.isAfter(startInstant)) {
            return List.of();
        }

        ZoneRules rules = to.getRules();
        TreeSet<Instant> breakpoints = new TreeSet<>();
        breakpoints.add(startInstant);
        breakpoints.add(endInstant);

        LocalDate startDate = startInstant.atZone(to).toLocalDate();
        LocalDate endDate = endInstant.atZone(to).toLocalDate();
        for (LocalDate day = startDate.plusDays(1); !day.isAfter(endDate); day = day.plusDays(1)) {
            Instant midnight = day.atStartOfDay(to).toInstant();
            if (midnight.isAfter(startInstant) && midnight.isBefore(endInstant)) {
                breakpoints.add(midnight);
            }
        }

        for (ZoneOffsetTransition transition = rules.nextTransition(startInstant);
             transition != null && transition.getInstant().isBefore(endInstant);
             transition = rules.nextTransition(transition.getInstant())) {
            breakpoints.add(transition.getInstant());
        }

        List<Instant> points = new ArrayList<>(breakpoints);
        List<Segment> segments = new ArrayList<>();
        for (int index = 0; index < points.size() - 1; index++) {
            Instant pieceStart = points.get(index);
            Instant pieceEnd = points.get(index + 1);
            if (!pieceEnd.isAfter(pieceStart)) {
                continue;
            }

            LocalDateTime wallStart = LocalDateTime.ofInstant(pieceStart, to);
            ZoneOffset before = rules.getOffset(pieceEnd.minusNanos(1));
            ZoneOffset after = rules.getOffset(pieceEnd);
            LocalDateTime wallEnd = !before.equals(after)
                    ? LocalDateTime.ofInstant(pieceEnd, before)
                    : LocalDateTime.ofInstant(pieceEnd, to);
            if (wallEnd.toLocalTime().equals(LocalTime.MIDNIGHT)) {
                wallEnd = wallEnd.minusSeconds(1);
            }
            if (!wallEnd.isAfter(wallStart)) {
                continue;
            }
            segments.add(new Segment(wallStart.toLocalDate(), wallStart.toLocalTime(), wallEnd.toLocalTime()));
        }
        return segments;
    }
}

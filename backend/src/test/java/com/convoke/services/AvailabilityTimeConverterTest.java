package com.convoke.services;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AvailabilityTimeConverterTest {

    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final ZoneId TOKYO = ZoneId.of("Asia/Tokyo");
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final LocalDate WINTER_DATE = LocalDate.of(2026, 3, 2);

    private final AvailabilityTimeConverter converter = new AvailabilityTimeConverter();

    @Test
    void convertsARegularWallTimeBetweenZones() {
        LocalDateTime converted = converter.convert(
                WINTER_DATE, LocalTime.of(10, 0), NEW_YORK, UTC);

        assertThat(converted).isEqualTo(LocalDateTime.of(2026, 3, 2, 15, 0));
    }

    @Test
    void conversionRollsOverToTheNextDayForwardAndBackward() {
        assertThat(converter.convert(WINTER_DATE, LocalTime.of(20, 0), UTC, TOKYO))
                .isEqualTo(LocalDateTime.of(2026, 3, 3, 5, 0));
        assertThat(converter.convert(WINTER_DATE, LocalTime.of(2, 0), TOKYO, UTC))
                .isEqualTo(LocalDateTime.of(2026, 3, 1, 17, 0));
    }

    @Test
    void aDstGapShiftsTheConvertedTimeForwardByTheGap() {
        LocalDate gapDay = LocalDate.of(2026, 3, 8);

        assertThat(converter.convert(gapDay, LocalTime.of(2, 30), NEW_YORK, UTC))
                .isEqualTo(LocalDateTime.of(2026, 3, 8, 7, 30));
    }

    @Test
    void aDstOverlapTakesTheEarlierInstant() {
        LocalDate overlapDay = LocalDate.of(2026, 11, 1);

        assertThat(converter.convert(overlapDay, LocalTime.of(1, 30), NEW_YORK, UTC))
                .isEqualTo(LocalDateTime.of(2026, 11, 1, 5, 30));
    }

    @Test
    void splitAtMidnightProducesOneSegmentWhenTheWindowStaysOnOneDay() {
        List<AvailabilityTimeConverter.Segment> segments = converter.splitAtMidnight(
                WINTER_DATE, LocalTime.of(9, 0), LocalTime.of(12, 0), UTC, UTC);

        assertThat(segments).containsExactly(
                new AvailabilityTimeConverter.Segment(WINTER_DATE, LocalTime.of(9, 0), LocalTime.of(12, 0)));
    }

    @Test
    void splitAtMidnightSplitsAWindowCrossingViewerMidnight() {
        List<AvailabilityTimeConverter.Segment> segments = converter.splitAtMidnight(
                WINTER_DATE, LocalTime.of(14, 30), LocalTime.of(15, 30), UTC, TOKYO);

        assertThat(segments).containsExactly(
                new AvailabilityTimeConverter.Segment(
                        LocalDate.of(2026, 3, 2), LocalTime.of(23, 30), LocalTime.of(23, 59, 59)),
                new AvailabilityTimeConverter.Segment(
                        LocalDate.of(2026, 3, 3), LocalTime.MIDNIGHT, LocalTime.of(0, 30)));
    }

    @Test
    void splitAtMidnightDoesNotCreateAnEmptySegmentWhenTheWindowEndsAtMidnight() {
        List<AvailabilityTimeConverter.Segment> segments = converter.splitAtMidnight(
                WINTER_DATE, LocalTime.of(14, 0), LocalTime.of(15, 0), UTC, TOKYO);

        assertThat(segments).containsExactly(
                new AvailabilityTimeConverter.Segment(
                        LocalDate.of(2026, 3, 2), LocalTime.of(23, 0), LocalTime.of(23, 59, 59)));
    }

    @Test
    void splitAtMidnightSplitsAWindowAcrossAFallBackTransitionInTheViewerZone() {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        LocalDate fallBackDay = LocalDate.of(2026, 10, 25);

        List<AvailabilityTimeConverter.Segment> segments = converter.splitAtMidnight(
                fallBackDay, LocalTime.of(0, 30), LocalTime.of(1, 30), UTC, berlin);

        assertThat(segments).containsExactlyInAnyOrder(
                new AvailabilityTimeConverter.Segment(
                        fallBackDay, LocalTime.of(2, 30), LocalTime.of(3, 0)),
                new AvailabilityTimeConverter.Segment(
                        fallBackDay, LocalTime.of(2, 0), LocalTime.of(2, 30)));
    }

    @Test
    void splitAtMidnightSplitsAWindowAcrossAFallBackTransitionWhenWallEndIsBeforeWallStart() {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        LocalDate fallBackDay = LocalDate.of(2026, 10, 25);

        List<AvailabilityTimeConverter.Segment> segments = converter.splitAtMidnight(
                fallBackDay, LocalTime.of(0, 45), LocalTime.of(1, 30), UTC, berlin);

        assertThat(segments).containsExactlyInAnyOrder(
                new AvailabilityTimeConverter.Segment(
                        fallBackDay, LocalTime.of(2, 45), LocalTime.of(3, 0)),
                new AvailabilityTimeConverter.Segment(
                        fallBackDay, LocalTime.of(2, 0), LocalTime.of(2, 30)));
    }

    @Test
    void splitAtMidnightSplitsAWindowAcrossASpringForwardTransitionInTheViewerZone() {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        LocalDate springDay = LocalDate.of(2026, 3, 29);

        List<AvailabilityTimeConverter.Segment> segments = converter.splitAtMidnight(
                springDay, LocalTime.of(0, 30), LocalTime.of(1, 30), UTC, berlin);

        assertThat(segments).containsExactlyInAnyOrder(
                new AvailabilityTimeConverter.Segment(
                        springDay, LocalTime.of(1, 30), LocalTime.of(2, 0)),
                new AvailabilityTimeConverter.Segment(
                        springDay, LocalTime.of(3, 0), LocalTime.of(3, 30)));
    }

    @Test
    void splitAtMidnightHandlesAWindowEndingExactlyAtATransition() {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        LocalDate fallBackDay = LocalDate.of(2026, 10, 25);

        List<AvailabilityTimeConverter.Segment> segments = converter.splitAtMidnight(
                fallBackDay, LocalTime.of(0, 30), LocalTime.of(1, 0), UTC, berlin);

        assertThat(segments).containsExactly(
                new AvailabilityTimeConverter.Segment(
                        fallBackDay, LocalTime.of(2, 30), LocalTime.of(3, 0)));
    }

    @Test
    void splitAtMidnightHandlesAWindowStartingExactlyAtATransition() {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        LocalDate fallBackDay = LocalDate.of(2026, 10, 25);

        List<AvailabilityTimeConverter.Segment> segments = converter.splitAtMidnight(
                fallBackDay, LocalTime.of(1, 0), LocalTime.of(1, 30), UTC, berlin);

        assertThat(segments).containsExactly(
                new AvailabilityTimeConverter.Segment(
                        fallBackDay, LocalTime.of(2, 0), LocalTime.of(2, 30)));
    }
}

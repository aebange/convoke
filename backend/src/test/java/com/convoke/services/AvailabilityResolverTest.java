package com.convoke.services;

import com.convoke.models.availability.AvailabilityDayStatus;
import com.convoke.models.availability.AvailabilityKind;
import com.convoke.models.availability.AvailabilityStatus;
import com.convoke.models.availability.GetAvailabilityDTO;
import com.convoke.models.availability.GetAvailabilitySummaryDTO;
import com.convoke.models.members.GetMemberDTO;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AvailabilityResolverTest {

    private static final LocalDate MONDAY = LocalDate.of(2026, 3, 2);
    private static final LocalDate TUESDAY = MONDAY.plusDays(1);
    private static final LocalDate WEDNESDAY = MONDAY.plusDays(2);
    private static final LocalDate SUNDAY = MONDAY.plusDays(6);

    private final AvailabilityResolver resolver = new AvailabilityResolver(new AvailabilityTimeConverter());

    @Test
    void dayWithoutEntriesGivesNone() {
        GetAvailabilitySummaryDTO summary = resolve(
                List.of(member(1, "Alice")),
                List.of());

        assertThat(summary.getFrom()).isEqualTo(MONDAY);
        assertThat(summary.getTo()).isEqualTo(SUNDAY);
        assertThat(daysOf(summary, 1)).hasSize(7);
        for (GetAvailabilitySummaryDTO.DaySummary day : daysOf(summary, 1)) {
            assertThat(day.getStatus()).isEqualTo(AvailabilityDayStatus.NONE);
            assertThat(day.getWindows()).isEmpty();
        }
    }

    @Test
    void dayEntriesGiveTheirStatus() {
        GetAvailabilitySummaryDTO summary = resolve(
                List.of(member(1, "Alice")),
                List.of(
                        entry(1, AvailabilityKind.DAY, AvailabilityStatus.FREE, MONDAY, null, null, null),
                        entry(1, AvailabilityKind.DAY, AvailabilityStatus.BUSY, TUESDAY, null, null, null)));

        assertThat(dayOf(summary, 1, MONDAY).getStatus()).isEqualTo(AvailabilityDayStatus.FREE);
        assertThat(dayOf(summary, 1, TUESDAY).getStatus()).isEqualTo(AvailabilityDayStatus.BUSY);
        assertThat(dayOf(summary, 1, WEDNESDAY).getStatus()).isEqualTo(AvailabilityDayStatus.NONE);
    }

    @Test
    void weeklyWholeDayAppliesOnMatchingWeekdayOnly() {
        GetAvailabilitySummaryDTO summary = resolve(
                List.of(member(1, "Alice")),
                List.of(entry(1, AvailabilityKind.WEEKLY, AvailabilityStatus.FREE, null, 1, null, null)));

        assertThat(dayOf(summary, 1, MONDAY).getStatus()).isEqualTo(AvailabilityDayStatus.FREE);
        assertThat(dayOf(summary, 1, TUESDAY).getStatus()).isEqualTo(AvailabilityDayStatus.NONE);
    }

    @Test
    void dayEntryOverridesWeeklyEntryOnSameDate() {
        GetAvailabilitySummaryDTO summary = resolve(
                List.of(member(1, "Alice")),
                List.of(
                        entry(1, AvailabilityKind.WEEKLY, AvailabilityStatus.BUSY, null, 1, null, null),
                        entry(1, AvailabilityKind.DAY, AvailabilityStatus.FREE, MONDAY, null, null, null)));

        assertThat(dayOf(summary, 1, MONDAY).getStatus()).isEqualTo(AvailabilityDayStatus.FREE);
    }

    @Test
    void blockSuppressesWeeklyEntriesOnThatDate() {
        GetAvailabilitySummaryDTO summary = resolve(
                List.of(member(1, "Alice")),
                List.of(
                        entry(1, AvailabilityKind.WEEKLY, AvailabilityStatus.BUSY, null, 1, null, null),
                        entry(1, AvailabilityKind.BLOCK, AvailabilityStatus.FREE, MONDAY,
                                null, LocalTime.of(9, 0), LocalTime.of(12, 0))));

        GetAvailabilitySummaryDTO.DaySummary monday = dayOf(summary, 1, MONDAY);
        assertThat(monday.getStatus()).isEqualTo(AvailabilityDayStatus.PARTIAL);
        assertThat(monday.getWindows()).hasSize(1);
        assertThat(monday.getWindows().get(0).getStartTime()).isEqualTo(LocalTime.of(9, 0));
    }

    @Test
    void busyBlockInsideFreeDayGivesPartial() {
        GetAvailabilitySummaryDTO summary = resolve(
                List.of(member(1, "Alice")),
                List.of(
                        entry(1, AvailabilityKind.DAY, AvailabilityStatus.FREE, MONDAY, null, null, null),
                        entry(1, AvailabilityKind.BLOCK, AvailabilityStatus.BUSY, MONDAY,
                                null, LocalTime.of(9, 0), LocalTime.of(12, 0))));

        GetAvailabilitySummaryDTO.DaySummary monday = dayOf(summary, 1, MONDAY);
        assertThat(monday.getStatus()).isEqualTo(AvailabilityDayStatus.PARTIAL);
        assertThat(monday.getWindows()).hasSize(1);
        assertThat(monday.getWindows().get(0).getStatus()).isEqualTo(AvailabilityStatus.BUSY);
    }

    @Test
    void timedWeeklyEntryGivesPartial() {
        GetAvailabilitySummaryDTO summary = resolve(
                List.of(member(1, "Alice")),
                List.of(entry(1, AvailabilityKind.WEEKLY, AvailabilityStatus.BUSY, null, 1,
                        LocalTime.of(18, 0), LocalTime.of(20, 0))));

        GetAvailabilitySummaryDTO.DaySummary monday = dayOf(summary, 1, MONDAY);
        assertThat(monday.getStatus()).isEqualTo(AvailabilityDayStatus.PARTIAL);
        assertThat(monday.getWindows()).hasSize(1);
        assertThat(monday.getWindows().get(0).getStartTime()).isEqualTo(LocalTime.of(18, 0));
    }

    @Test
    void matchingTimedWindowKeepsTheWholeDayStatusButStaysListed() {
        GetAvailabilitySummaryDTO summary = resolve(
                List.of(member(1, "Alice")),
                List.of(
                        entry(1, AvailabilityKind.DAY, AvailabilityStatus.BUSY, MONDAY, null, null, null),
                        entry(1, AvailabilityKind.BLOCK, AvailabilityStatus.BUSY, MONDAY,
                                null, LocalTime.of(9, 0), LocalTime.of(12, 0))));

        GetAvailabilitySummaryDTO.DaySummary monday = dayOf(summary, 1, MONDAY);
        assertThat(monday.getStatus()).isEqualTo(AvailabilityDayStatus.BUSY);
        assertThat(monday.getWindows()).hasSize(1);
    }

    @Test
    void conflictingWeeklyWholeDayEntriesResolveToBusy() {
        GetAvailabilitySummaryDTO summary = resolve(
                List.of(member(1, "Alice")),
                List.of(
                        entry(1, AvailabilityKind.WEEKLY, AvailabilityStatus.FREE, null, 1, null, null),
                        entry(1, AvailabilityKind.WEEKLY, AvailabilityStatus.BUSY, null, 1, null, null)));

        assertThat(dayOf(summary, 1, MONDAY).getStatus()).isEqualTo(AvailabilityDayStatus.BUSY);
    }

    @Test
    void everyDateIsPresentAndWindowsAreSorted() {
        GetAvailabilitySummaryDTO summary = resolve(
                List.of(member(1, "Alice"), member(2, "Bob")),
                List.of(
                        entry(1, AvailabilityKind.BLOCK, AvailabilityStatus.FREE, WEDNESDAY,
                                null, LocalTime.of(14, 0), LocalTime.of(16, 0)),
                        entry(1, AvailabilityKind.BLOCK, AvailabilityStatus.BUSY, WEDNESDAY,
                                null, LocalTime.of(9, 0), LocalTime.of(11, 0))));

        assertThat(daysOf(summary, 1)).hasSize(7);
        assertThat(daysOf(summary, 1).get(0).getDate()).isEqualTo(MONDAY);
        assertThat(daysOf(summary, 1).get(6).getDate()).isEqualTo(SUNDAY);

        GetAvailabilitySummaryDTO.DaySummary wednesday = dayOf(summary, 1, WEDNESDAY);
        assertThat(wednesday.getStatus()).isEqualTo(AvailabilityDayStatus.PARTIAL);
        assertThat(wednesday.getWindows()).extracting(GetAvailabilitySummaryDTO.WindowSummary::getStartTime)
                .containsExactly(LocalTime.of(9, 0), LocalTime.of(14, 0));

        assertThat(daysOf(summary, 2)).hasSize(7);
        for (GetAvailabilitySummaryDTO.DaySummary day : daysOf(summary, 2)) {
            assertThat(day.getStatus()).isEqualTo(AvailabilityDayStatus.NONE);
        }
    }

    @Test
    void blockShiftsIntoViewerZone() {
        GetAvailabilitySummaryDTO summary = resolve(
                MONDAY, SUNDAY,
                List.of(member(1, "Alice")),
                List.of(entry(1, AvailabilityKind.BLOCK, AvailabilityStatus.BUSY, MONDAY,
                        null, LocalTime.of(9, 0), LocalTime.of(12, 0), "America/New_York")),
                "Europe/London");

        GetAvailabilitySummaryDTO.DaySummary monday = dayOf(summary, 1, MONDAY);
        assertThat(monday.getStatus()).isEqualTo(AvailabilityDayStatus.PARTIAL);
        assertThat(monday.getWindows()).hasSize(1);
        assertThat(monday.getWindows().get(0).getStartTime()).isEqualTo(LocalTime.of(14, 0));
        assertThat(monday.getWindows().get(0).getEndTime()).isEqualTo(LocalTime.of(17, 0));
        assertThat(dayOf(summary, 1, TUESDAY).getStatus()).isEqualTo(AvailabilityDayStatus.NONE);
    }

    @Test
    void blockCrossingViewerMidnightBecomesTwoDayWindows() {
        GetAvailabilitySummaryDTO summary = resolve(
                MONDAY, SUNDAY,
                List.of(member(1, "Alice")),
                List.of(entry(1, AvailabilityKind.BLOCK, AvailabilityStatus.BUSY, MONDAY,
                        null, LocalTime.of(9, 0), LocalTime.of(12, 0), "America/New_York")),
                "Asia/Tokyo");

        GetAvailabilitySummaryDTO.DaySummary monday = dayOf(summary, 1, MONDAY);
        assertThat(monday.getStatus()).isEqualTo(AvailabilityDayStatus.PARTIAL);
        assertThat(monday.getWindows()).hasSize(1);
        assertThat(monday.getWindows().get(0).getStartTime()).isEqualTo(LocalTime.of(23, 0));
        assertThat(monday.getWindows().get(0).getEndTime()).isEqualTo(LocalTime.of(23, 59, 59));

        GetAvailabilitySummaryDTO.DaySummary tuesday = dayOf(summary, 1, TUESDAY);
        assertThat(tuesday.getStatus()).isEqualTo(AvailabilityDayStatus.PARTIAL);
        assertThat(tuesday.getWindows()).hasSize(1);
        assertThat(tuesday.getWindows().get(0).getStartTime()).isEqualTo(LocalTime.MIDNIGHT);
        assertThat(tuesday.getWindows().get(0).getEndTime()).isEqualTo(LocalTime.of(2, 0));

        assertThat(dayOf(summary, 1, WEDNESDAY).getStatus()).isEqualTo(AvailabilityDayStatus.NONE);
    }

    @Test
    void timedWeeklyLandsOnShiftedWeekday() {
        GetAvailabilitySummaryDTO summary = resolve(
                MONDAY, SUNDAY,
                List.of(member(1, "Alice")),
                List.of(entry(1, AvailabilityKind.WEEKLY, AvailabilityStatus.BUSY, null, 1,
                        LocalTime.of(22, 0), LocalTime.of(23, 0), "America/New_York")),
                "Europe/London");

        assertThat(dayOf(summary, 1, MONDAY).getStatus()).isEqualTo(AvailabilityDayStatus.NONE);

        GetAvailabilitySummaryDTO.DaySummary tuesday = dayOf(summary, 1, TUESDAY);
        assertThat(tuesday.getStatus()).isEqualTo(AvailabilityDayStatus.PARTIAL);
        assertThat(tuesday.getWindows()).hasSize(1);
        assertThat(tuesday.getWindows().get(0).getStartTime()).isEqualTo(LocalTime.of(3, 0));
        assertThat(tuesday.getWindows().get(0).getEndTime()).isEqualTo(LocalTime.of(4, 0));
        assertThat(dayOf(summary, 1, WEDNESDAY).getStatus()).isEqualTo(AvailabilityDayStatus.NONE);
    }

    @Test
    void timedWeeklyUsesTheRightOffsetOnEitherSideOfDst() {
        LocalDate rangeEnd = MONDAY.plusDays(14);
        GetAvailabilitySummaryDTO summary = resolve(
                MONDAY, rangeEnd,
                List.of(member(1, "Alice")),
                List.of(entry(1, AvailabilityKind.WEEKLY, AvailabilityStatus.BUSY, null, 1,
                        LocalTime.of(9, 0), LocalTime.of(10, 0), "America/New_York")),
                "Europe/London");

        assertThat(dayOf(summary, 1, MONDAY).getWindows().get(0).getStartTime())
                .isEqualTo(LocalTime.of(14, 0));
        assertThat(dayOf(summary, 1, MONDAY).getWindows().get(0).getEndTime())
                .isEqualTo(LocalTime.of(15, 0));
        LocalDate afterDst = MONDAY.plusDays(7);
        assertThat(dayOf(summary, 1, afterDst).getWindows().get(0).getStartTime())
                .isEqualTo(LocalTime.of(13, 0));
        assertThat(dayOf(summary, 1, afterDst).getWindows().get(0).getEndTime())
                .isEqualTo(LocalTime.of(14, 0));
    }

    @Test
    void blockHidesWeeklyOnTheViewerDateItLandsOn() {
        GetAvailabilitySummaryDTO summary = resolve(
                MONDAY, SUNDAY,
                List.of(member(1, "Alice")),
                List.of(
                        entry(1, AvailabilityKind.BLOCK, AvailabilityStatus.BUSY, MONDAY,
                                null, LocalTime.of(9, 0), LocalTime.of(12, 0), "America/New_York"),
                        entry(1, AvailabilityKind.WEEKLY, AvailabilityStatus.BUSY, null, 2,
                                null, null, null)),
                "Asia/Tokyo");

        assertThat(dayOf(summary, 1, TUESDAY).getStatus()).isEqualTo(AvailabilityDayStatus.PARTIAL);
        assertThat(dayOf(summary, 1, TUESDAY).getWindows()).hasSize(1);
    }

    @Test
    void dayAndWholeDayWeeklyAreUnchangedForAnyViewerZone() {
        List<GetAvailabilityDTO> entries = List.of(
                entry(1, AvailabilityKind.DAY, AvailabilityStatus.FREE, MONDAY, null, null, null),
                entry(1, AvailabilityKind.WEEKLY, AvailabilityStatus.BUSY, null, 2, null, null));
        for (String zone : List.of("Asia/Tokyo", "America/New_York", "Europe/London")) {
            GetAvailabilitySummaryDTO summary = resolve(
                    MONDAY, SUNDAY, List.of(member(1, "Alice")), entries, zone);

            assertThat(dayOf(summary, 1, MONDAY).getStatus()).isEqualTo(AvailabilityDayStatus.FREE);
            assertThat(dayOf(summary, 1, MONDAY).getWindows()).isEmpty();
            assertThat(dayOf(summary, 1, TUESDAY).getStatus()).isEqualTo(AvailabilityDayStatus.BUSY);
            assertThat(dayOf(summary, 1, TUESDAY).getWindows()).isEmpty();
            assertThat(dayOf(summary, 1, WEDNESDAY).getStatus()).isEqualTo(AvailabilityDayStatus.NONE);
        }
    }

    @Test
    void withoutViewerZoneTimesAreReturnedAsStored() {
        GetAvailabilitySummaryDTO summary = resolve(
                MONDAY, SUNDAY,
                List.of(member(1, "Alice")),
                List.of(
                        entry(1, AvailabilityKind.BLOCK, AvailabilityStatus.BUSY, MONDAY,
                                null, LocalTime.of(9, 0), LocalTime.of(12, 0), "America/New_York"),
                        entry(1, AvailabilityKind.WEEKLY, AvailabilityStatus.BUSY, null, 2,
                                LocalTime.of(18, 0), LocalTime.of(20, 0), "America/New_York")),
                null);

        GetAvailabilitySummaryDTO.DaySummary monday = dayOf(summary, 1, MONDAY);
        assertThat(monday.getWindows()).extracting(GetAvailabilitySummaryDTO.WindowSummary::getStartTime)
                .containsExactly(LocalTime.of(9, 0));
        assertThat(monday.getWindows().get(0).getEndTime()).isEqualTo(LocalTime.of(12, 0));

        GetAvailabilitySummaryDTO.DaySummary tuesday = dayOf(summary, 1, TUESDAY);
        assertThat(tuesday.getWindows()).extracting(GetAvailabilitySummaryDTO.WindowSummary::getStartTime)
                .containsExactly(LocalTime.of(18, 0));
        assertThat(tuesday.getWindows().get(0).getEndTime()).isEqualTo(LocalTime.of(20, 0));
    }

    private GetAvailabilitySummaryDTO resolve(List<GetMemberDTO> members, List<GetAvailabilityDTO> entries) {
        return resolve(MONDAY, SUNDAY, members, entries, null);
    }

    private GetAvailabilitySummaryDTO resolve(LocalDate from,
                                              LocalDate to,
                                              List<GetMemberDTO> members,
                                              List<GetAvailabilityDTO> entries,
                                              String viewerTimeZone) {
        ZoneId viewerZone = viewerTimeZone != null ? ZoneId.of(viewerTimeZone) : null;
        return resolver.resolve(from, to, members, entries, viewerZone);
    }

    private static List<GetAvailabilitySummaryDTO.DaySummary> daysOf(GetAvailabilitySummaryDTO summary,
                                                                      int memberId) {
        return summary.getMembers().stream()
                .filter(member -> member.getMemberId() == memberId)
                .findFirst()
                .orElseThrow()
                .getDays();
    }

    private static GetAvailabilitySummaryDTO.DaySummary dayOf(GetAvailabilitySummaryDTO summary,
                                                              int memberId,
                                                              LocalDate date) {
        return daysOf(summary, memberId).stream()
                .filter(day -> day.getDate().equals(date))
                .findFirst()
                .orElseThrow();
    }

    private static GetMemberDTO member(int id, String displayName) {
        GetMemberDTO member = new GetMemberDTO();
        member.setId(id);
        member.setDisplayName(displayName);
        return member;
    }

    private static GetAvailabilityDTO entry(int memberId,
                                            AvailabilityKind kind,
                                            AvailabilityStatus status,
                                            LocalDate date,
                                            Integer dayOfWeek,
                                            LocalTime startTime,
                                            LocalTime endTime) {
        return entry(memberId, kind, status, date, dayOfWeek, startTime, endTime, null);
    }

    private static GetAvailabilityDTO entry(int memberId,
                                            AvailabilityKind kind,
                                            AvailabilityStatus status,
                                            LocalDate date,
                                            Integer dayOfWeek,
                                            LocalTime startTime,
                                            LocalTime endTime,
                                            String timeZone) {
        GetAvailabilityDTO entry = new GetAvailabilityDTO();
        entry.setMemberId(memberId);
        entry.setDisplayName("Member " + memberId);
        entry.setKind(kind);
        entry.setStatus(status);
        entry.setDate(date);
        entry.setDayOfWeek(dayOfWeek);
        entry.setStartTime(startTime);
        entry.setEndTime(endTime);
        entry.setTimeZone(timeZone);
        return entry;
    }
}

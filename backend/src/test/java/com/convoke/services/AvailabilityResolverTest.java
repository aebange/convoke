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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AvailabilityResolverTest {

    private static final LocalDate MONDAY = LocalDate.of(2026, 3, 2);
    private static final LocalDate TUESDAY = MONDAY.plusDays(1);
    private static final LocalDate WEDNESDAY = MONDAY.plusDays(2);
    private static final LocalDate SUNDAY = MONDAY.plusDays(6);

    private final AvailabilityResolver resolver = new AvailabilityResolver();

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

    private GetAvailabilitySummaryDTO resolve(List<GetMemberDTO> members, List<GetAvailabilityDTO> entries) {
        return resolver.resolve(MONDAY, SUNDAY, members, entries);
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
        GetAvailabilityDTO entry = new GetAvailabilityDTO();
        entry.setMemberId(memberId);
        entry.setDisplayName("Member " + memberId);
        entry.setKind(kind);
        entry.setStatus(status);
        entry.setDate(date);
        entry.setDayOfWeek(dayOfWeek);
        entry.setStartTime(startTime);
        entry.setEndTime(endTime);
        return entry;
    }
}

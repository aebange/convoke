package com.convoke.services;

import com.convoke.models.availability.AvailabilityDayStatus;
import com.convoke.models.availability.AvailabilityKind;
import com.convoke.models.availability.AvailabilityStatus;
import com.convoke.models.availability.GetAvailabilityDTO;
import com.convoke.models.availability.GetAvailabilitySummaryDTO;
import com.convoke.models.members.GetMemberDTO;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Resolves the DAY, BLOCK and WEEKLY availability entries into one status per member and
 * date. It is pure and stateless: it performs no database access and holds no state
 * between calls.
 *
 * <p>Rules:
 * <ol>
 *   <li>One-off entries (DAY or BLOCK) on a date hide the weekly pattern for that date.</li>
 *   <li>The whole-day layer is the DAY entry, or a weekly entry without times when no
 *       one-off entry exists. Conflicting weekly whole-day entries resolve to BUSY.</li>
 *   <li>The timed layer is the BLOCK entries on the date, or the timed weekly entries for
 *       the weekday when the weekly pattern applies.</li>
 *   <li>A date with only timed windows, or with a timed window of the opposite status, is
 *       PARTIAL. A date with no layers is NONE.</li>
 * </ol>
 */
@Component
public class AvailabilityResolver {

    private static final Comparator<GetAvailabilitySummaryDTO.WindowSummary> WINDOW_ORDER =
            Comparator.comparing(GetAvailabilitySummaryDTO.WindowSummary::getStartTime,
                            Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(GetAvailabilitySummaryDTO.WindowSummary::getEndTime,
                            Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(GetAvailabilitySummaryDTO.WindowSummary::getStatus,
                            Comparator.nullsLast(Comparator.naturalOrder()));

    public GetAvailabilitySummaryDTO resolve(LocalDate from,
                                             LocalDate to,
                                             List<GetMemberDTO> members,
                                             List<GetAvailabilityDTO> entries) {
        Map<Integer, List<GetAvailabilityDTO>> entriesByMember = new HashMap<>();
        for (GetAvailabilityDTO entry : entries) {
            entriesByMember.computeIfAbsent(entry.getMemberId(), memberId -> new ArrayList<>()).add(entry);
        }

        GetAvailabilitySummaryDTO summary = new GetAvailabilitySummaryDTO();
        summary.setFrom(from);
        summary.setTo(to);

        List<GetAvailabilitySummaryDTO.MemberSummary> memberSummaries = new ArrayList<>();
        for (GetMemberDTO member : members) {
            memberSummaries.add(resolveMember(
                    member,
                    entriesByMember.getOrDefault(member.getId(), List.of()),
                    from,
                    to));
        }
        summary.setMembers(memberSummaries);
        return summary;
    }

    private GetAvailabilitySummaryDTO.MemberSummary resolveMember(GetMemberDTO member,
                                                                  List<GetAvailabilityDTO> entries,
                                                                  LocalDate from,
                                                                  LocalDate to) {
        GetAvailabilitySummaryDTO.MemberSummary summary = new GetAvailabilitySummaryDTO.MemberSummary();
        summary.setMemberId(member.getId());
        summary.setDisplayName(member.getDisplayName());

        List<GetAvailabilitySummaryDTO.DaySummary> days = new ArrayList<>();
        for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
            days.add(resolveDay(date, entries));
        }
        summary.setDays(days);
        return summary;
    }

    private GetAvailabilitySummaryDTO.DaySummary resolveDay(LocalDate date,
                                                            List<GetAvailabilityDTO> entries) {
        int weekday = date.getDayOfWeek().getValue();

        AvailabilityStatus dayStatus = null;
        List<GetAvailabilityDTO> blocks = new ArrayList<>();
        boolean hasOneOff = false;
        for (GetAvailabilityDTO entry : entries) {
            if (entry.getDate() == null || !entry.getDate().equals(date)) {
                continue;
            }
            if (entry.getKind() == AvailabilityKind.DAY) {
                dayStatus = entry.getStatus();
                hasOneOff = true;
            } else if (entry.getKind() == AvailabilityKind.BLOCK) {
                blocks.add(entry);
                hasOneOff = true;
            }
        }

        AvailabilityStatus weeklyWholeDay = null;
        List<GetAvailabilityDTO> timedEntries = new ArrayList<>(blocks);
        if (!hasOneOff) {
            for (GetAvailabilityDTO entry : entries) {
                if (entry.getKind() != AvailabilityKind.WEEKLY
                        || entry.getDayOfWeek() == null
                        || entry.getDayOfWeek() != weekday) {
                    continue;
                }
                if (entry.getStartTime() == null) {
                    weeklyWholeDay = mergeWholeDay(weeklyWholeDay, entry.getStatus());
                } else {
                    timedEntries.add(entry);
                }
            }
        }

        AvailabilityStatus wholeDay = dayStatus != null ? dayStatus : weeklyWholeDay;

        List<GetAvailabilitySummaryDTO.WindowSummary> windows = new ArrayList<>();
        for (GetAvailabilityDTO timed : timedEntries) {
            windows.add(toWindow(timed));
        }
        windows.sort(WINDOW_ORDER);

        GetAvailabilitySummaryDTO.DaySummary day = new GetAvailabilitySummaryDTO.DaySummary();
        day.setDate(date);
        day.setStatus(resolveStatus(wholeDay, windows));
        day.setWindows(windows);
        return day;
    }

    private AvailabilityStatus mergeWholeDay(AvailabilityStatus current, AvailabilityStatus next) {
        if (current == AvailabilityStatus.BUSY || next == AvailabilityStatus.BUSY) {
            return AvailabilityStatus.BUSY;
        }
        return AvailabilityStatus.FREE;
    }

    private AvailabilityDayStatus resolveStatus(AvailabilityStatus wholeDay,
                                                 List<GetAvailabilitySummaryDTO.WindowSummary> windows) {
        if (wholeDay == null && windows.isEmpty()) {
            return AvailabilityDayStatus.NONE;
        }
        if (wholeDay != null && windows.stream().allMatch(window -> window.getStatus() == wholeDay)) {
            return wholeDay == AvailabilityStatus.FREE
                    ? AvailabilityDayStatus.FREE
                    : AvailabilityDayStatus.BUSY;
        }
        return AvailabilityDayStatus.PARTIAL;
    }

    private GetAvailabilitySummaryDTO.WindowSummary toWindow(GetAvailabilityDTO entry) {
        GetAvailabilitySummaryDTO.WindowSummary window = new GetAvailabilitySummaryDTO.WindowSummary();
        LocalTime startTime = entry.getStartTime();
        LocalTime endTime = entry.getEndTime();
        window.setStartTime(startTime);
        window.setEndTime(endTime);
        window.setStatus(entry.getStatus());
        return window;
    }
}

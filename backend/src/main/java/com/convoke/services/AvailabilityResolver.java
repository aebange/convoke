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
import java.time.ZoneId;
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
 *
 * <p>When a viewer zone is supplied, timed entries are converted from the entry's stored
 * zone to the viewer zone and split at the viewer's midnights and DST transitions. DAY
 * entries and whole-day WEEKLY entries stay floating calendar days. The one-off-hides-
 * weekly rule is evaluated on the viewer's dates after conversion.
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

    private final AvailabilityTimeConverter timeConverter;

    public AvailabilityResolver(AvailabilityTimeConverter timeConverter) {
        this.timeConverter = timeConverter;
    }

    public GetAvailabilitySummaryDTO resolve(LocalDate from,
                                             LocalDate to,
                                             List<GetMemberDTO> members,
                                             List<GetAvailabilityDTO> entries,
                                             ZoneId viewerZone) {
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
                    to,
                    viewerZone));
        }
        summary.setMembers(memberSummaries);
        return summary;
    }

    private GetAvailabilitySummaryDTO.MemberSummary resolveMember(GetMemberDTO member,
                                                                  List<GetAvailabilityDTO> entries,
                                                                  LocalDate from,
                                                                  LocalDate to,
                                                                  ZoneId viewerZone) {
        MemberLayers layers = buildLayers(entries, from, to, viewerZone);

        GetAvailabilitySummaryDTO.MemberSummary summary = new GetAvailabilitySummaryDTO.MemberSummary();
        summary.setMemberId(member.getId());
        summary.setDisplayName(member.getDisplayName());

        List<GetAvailabilitySummaryDTO.DaySummary> days = new ArrayList<>();
        for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
            days.add(resolveDay(date, layers));
        }
        summary.setDays(days);
        return summary;
    }

    private MemberLayers buildLayers(List<GetAvailabilityDTO> entries,
                                     LocalDate from,
                                     LocalDate to,
                                     ZoneId viewerZone) {
        MemberLayers layers = new MemberLayers();
        for (GetAvailabilityDTO entry : entries) {
            switch (entry.getKind()) {
                case DAY -> addDay(layers, entry);
                case BLOCK -> addBlock(layers, entry, from, to, viewerZone);
                case WEEKLY -> addWeekly(layers, entry, from, to, viewerZone);
                default -> {
                }
            }
        }
        return layers;
    }

    private void addDay(MemberLayers layers, GetAvailabilityDTO entry) {
        if (entry.getDate() != null) {
            layers.dayStatuses.put(entry.getDate(), entry.getStatus());
        }
    }

    private void addBlock(MemberLayers layers,
                          GetAvailabilityDTO entry,
                          LocalDate from,
                          LocalDate to,
                          ZoneId viewerZone) {
        if (entry.getDate() == null || entry.getStartTime() == null || entry.getEndTime() == null) {
            return;
        }
        for (AvailabilityTimeConverter.Segment segment : segments(
                entry, entry.getDate(), entry.getStartTime(), entry.getEndTime(), viewerZone)) {
            if (segment.date().isBefore(from) || segment.date().isAfter(to)) {
                continue;
            }
            layers.blockWindows
                    .computeIfAbsent(segment.date(), date -> new ArrayList<>())
                    .add(toWindow(segment.startTime(), segment.endTime(), entry.getStatus()));
        }
    }

    private void addWeekly(MemberLayers layers,
                           GetAvailabilityDTO entry,
                           LocalDate from,
                           LocalDate to,
                           ZoneId viewerZone) {
        if (entry.getDayOfWeek() == null || entry.getDayOfWeek() < 1 || entry.getDayOfWeek() > 7) {
            return;
        }
        if (entry.getStartTime() == null || entry.getEndTime() == null) {
            layers.weeklyWholeDay.merge(entry.getDayOfWeek(), entry.getStatus(), this::mergeWholeDay);
            return;
        }

        LocalDate expansionFrom = from.minusDays(1);
        LocalDate expansionTo = to.plusDays(1);
        for (LocalDate entryDate = expansionFrom;
             !entryDate.isAfter(expansionTo);
             entryDate = entryDate.plusDays(1)) {
            if (entryDate.getDayOfWeek().getValue() != entry.getDayOfWeek()) {
                continue;
            }
            for (AvailabilityTimeConverter.Segment segment : segments(
                    entry, entryDate, entry.getStartTime(), entry.getEndTime(), viewerZone)) {
                if (segment.date().isBefore(from) || segment.date().isAfter(to)) {
                    continue;
                }
                layers.weeklyTimedWindows
                        .computeIfAbsent(segment.date(), date -> new ArrayList<>())
                        .add(toWindow(segment.startTime(), segment.endTime(), entry.getStatus()));
            }
        }
    }

    private List<AvailabilityTimeConverter.Segment> segments(GetAvailabilityDTO entry,
                                                             LocalDate date,
                                                             LocalTime startTime,
                                                             LocalTime endTime,
                                                             ZoneId viewerZone) {
        if (viewerZone == null) {
            return List.of(new AvailabilityTimeConverter.Segment(date, startTime, endTime));
        }
        ZoneId entryZone = entry.getTimeZone() != null ? ZoneId.of(entry.getTimeZone()) : viewerZone;
        return timeConverter.splitAtMidnight(date, startTime, endTime, entryZone, viewerZone);
    }

    private GetAvailabilitySummaryDTO.DaySummary resolveDay(LocalDate date, MemberLayers layers) {
        int weekday = date.getDayOfWeek().getValue();

        AvailabilityStatus dayStatus = layers.dayStatuses.get(date);
        List<GetAvailabilitySummaryDTO.WindowSummary> blockWindows = layers.blockWindows.get(date);
        boolean hasOneOff = dayStatus != null || blockWindows != null;

        AvailabilityStatus weeklyWholeDay = null;
        List<GetAvailabilitySummaryDTO.WindowSummary> windows = new ArrayList<>();
        if (blockWindows != null) {
            windows.addAll(blockWindows);
        }
        if (!hasOneOff) {
            weeklyWholeDay = layers.weeklyWholeDay.get(weekday);
            List<GetAvailabilitySummaryDTO.WindowSummary> weeklyWindows = layers.weeklyTimedWindows.get(date);
            if (weeklyWindows != null) {
                windows.addAll(weeklyWindows);
            }
        }
        windows.sort(WINDOW_ORDER);

        AvailabilityStatus wholeDay = dayStatus != null ? dayStatus : weeklyWholeDay;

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

    private GetAvailabilitySummaryDTO.WindowSummary toWindow(LocalTime startTime,
                                                             LocalTime endTime,
                                                             AvailabilityStatus status) {
        GetAvailabilitySummaryDTO.WindowSummary window = new GetAvailabilitySummaryDTO.WindowSummary();
        window.setStartTime(startTime);
        window.setEndTime(endTime);
        window.setStatus(status);
        return window;
    }

    private static final class MemberLayers {
        private final Map<LocalDate, AvailabilityStatus> dayStatuses = new HashMap<>();
        private final Map<LocalDate, List<GetAvailabilitySummaryDTO.WindowSummary>> blockWindows =
                new HashMap<>();
        private final Map<Integer, AvailabilityStatus> weeklyWholeDay = new HashMap<>();
        private final Map<LocalDate, List<GetAvailabilitySummaryDTO.WindowSummary>> weeklyTimedWindows =
                new HashMap<>();
    }
}

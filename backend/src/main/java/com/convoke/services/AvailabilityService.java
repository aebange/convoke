package com.convoke.services;

import com.convoke.models.availability.AvailabilityKind;
import com.convoke.models.availability.AvailabilityStatus;
import com.convoke.models.availability.GetAvailabilityDTO;
import com.convoke.models.availability.GetAvailabilitySummaryDTO;
import com.convoke.models.availability.SaveAvailabilityDTO;
import com.convoke.models.history.GroupHistoryAction;
import com.convoke.models.members.ActingMember;
import com.convoke.models.members.GetMemberDTO;
import com.convoke.utilities.TimeZones;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

@Service
public class AvailabilityService {

    public static final int DEFAULT_RANGE_DAYS = 90;
    public static final int MAX_RANGE_DAYS = 366;

    private static final int MAX_ENTRIES_PER_MEMBER = 500;
    private static final int MAX_DATE_YEARS = 2;
    private static final int RANGE_CONVERSION_PADDING_DAYS = 1;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");

    private final NamedParameterJdbcTemplate namedParameterJdbcTemplate;
    private final GroupHistoryService groupHistoryService;
    private final AvailabilityResolver availabilityResolver;
    private final AvailabilityTimeConverter availabilityTimeConverter;

    private record EntryShape(AvailabilityKind kind,
                              AvailabilityStatus status,
                              LocalDate date,
                              Integer dayOfWeek,
                              LocalTime startTime,
                              LocalTime endTime,
                              String timeZone) {
    }

    public record DateRange(LocalDate from, LocalDate to) {
    }

    public AvailabilityService(NamedParameterJdbcTemplate namedParameterJdbcTemplate,
                               GroupHistoryService groupHistoryService,
                               AvailabilityResolver availabilityResolver,
                               AvailabilityTimeConverter availabilityTimeConverter) {
        this.namedParameterJdbcTemplate = namedParameterJdbcTemplate;
        this.groupHistoryService = groupHistoryService;
        this.availabilityResolver = availabilityResolver;
        this.availabilityTimeConverter = availabilityTimeConverter;
    }

    /**
     * Applies the list endpoint's defaults (today .. today + 90 days) and validates the
     * range. Shared by the list and summary endpoints so both enforce the same limits.
     */
    public static DateRange resolveRange(LocalDate from, LocalDate to) {
        LocalDate rangeFrom = from != null ? from : LocalDate.now();
        LocalDate rangeTo = to != null ? to : rangeFrom.plusDays(DEFAULT_RANGE_DAYS);
        validateRange(rangeFrom, rangeTo);
        return new DateRange(rangeFrom, rangeTo);
    }

    private static void validateRange(LocalDate from, LocalDate to) {
        if (from == null || to == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A from and to date are required");
        }
        if (to.isBefore(from)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The to date must not be before the from date");
        }
        long inclusiveDays = ChronoUnit.DAYS.between(from, to) + 1;
        if (inclusiveDays > MAX_RANGE_DAYS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The date range must be " + MAX_RANGE_DAYS + " days or fewer");
        }
    }

    /**
     * Cross-checks the {@code {name}} path variable against the authenticated group id.
     * The group scope is always taken from the JWT principal; the path variable is never
     * trusted. A mismatch is reported as 404 so other groups' existence is not revealed.
     */
    public void assertGroupAccess(String groupName, int authenticatedGroupId) {
        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT id
                        FROM groups
                        WHERE id = :groupId
                          AND lower(name) = lower(:name)
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", authenticatedGroupId)
                        .addValue("name", groupName));

        if (!rs.next()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found");
        }
    }

    /**
     * Returns all members' entries in the group. DAY and BLOCK entries are limited to the
     * requested date range; WEEKLY entries are always returned because they apply every
     * week. Rows are fetched in stored-value order; conversion may change the displayed
     * order. When a viewer zone is supplied, timed entries are converted into that zone and
     * filtered on their converted span.
     */
    public List<GetAvailabilityDTO> list(int groupId,
                                         LocalDate from,
                                         LocalDate to,
                                         String viewerTimeZone) {
        validateRange(from, to);
        DateRange widened = widenRange(from, to);
        List<GetAvailabilityDTO> rawEntries = fetchEntries(groupId, widened.from(), widened.to());
        ZoneId viewerZone = resolveViewerZone(viewerTimeZone);

        List<GetAvailabilityDTO> entries = new ArrayList<>();
        for (GetAvailabilityDTO raw : rawEntries) {
            GetAvailabilityDTO entry = viewerZone != null ? convertForViewer(raw, viewerZone) : raw;
            if (entry.getKind() == AvailabilityKind.WEEKLY) {
                entries.add(entry);
                continue;
            }
            LocalDate entryDate = entry.getDate();
            LocalDate entryEndDate = entry.getEndDate() != null ? entry.getEndDate() : entryDate;
            if (entryDate != null && !entryEndDate.isBefore(from) && !entryDate.isAfter(to)) {
                entries.add(entry);
            }
        }
        return entries;
    }

    /**
     * Returns the resolved availability grid for every member of the group. The group is
     * taken from the authenticated principal; the path name is only cross-checked.
     */
    @Transactional(readOnly = true)
    public GetAvailabilitySummaryDTO summary(String groupName,
                                             int groupId,
                                             LocalDate from,
                                             LocalDate to,
                                             String viewerTimeZone) {
        assertGroupAccess(groupName, groupId);
        DateRange range = resolveRange(from, to);
        DateRange widened = widenRange(range.from(), range.to());
        List<GetAvailabilityDTO> entries = fetchEntries(groupId, widened.from(), widened.to());
        List<GetMemberDTO> members = fetchGroupMembers(groupId);
        ZoneId viewerZone = resolveViewerZone(viewerTimeZone);
        return availabilityResolver.resolve(
                range.from(), range.to(), members, entries, viewerZone);
    }

    private DateRange widenRange(LocalDate from, LocalDate to) {
        return new DateRange(
                from.minusDays(RANGE_CONVERSION_PADDING_DAYS),
                to.plusDays(RANGE_CONVERSION_PADDING_DAYS));
    }

    private ZoneId resolveViewerZone(String viewerTimeZone) {
        return viewerTimeZone != null ? ZoneId.of(TimeZones.validate(viewerTimeZone)) : null;
    }

    private List<GetAvailabilityDTO> fetchEntries(int groupId, LocalDate from, LocalDate to) {
        String sql = """
                SELECT a.id, a.member_id, m.display_name, a.kind, a.status,
                       a.on_date, a.day_of_week, a.start_time, a.end_time, a.time_zone
                FROM member_availability a
                JOIN members m ON m.id = a.member_id
                WHERE a.group_id = :groupId
                  AND (a.kind = 'WEEKLY' OR a.on_date BETWEEN :from AND :to)
                ORDER BY m.display_name ASC, a.member_id ASC, a.kind ASC,
                         a.on_date ASC NULLS LAST, a.day_of_week ASC NULLS LAST,
                         a.start_time ASC NULLS LAST, a.id ASC
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("groupId", groupId)
                .addValue("from", from)
                .addValue("to", to);

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);

        List<GetAvailabilityDTO> entries = new ArrayList<>();
        while (rs.next()) {
            entries.add(mapRowToDTO(rs));
        }
        return entries;
    }

    private GetAvailabilityDTO convertForViewer(GetAvailabilityDTO entry, ZoneId viewerZone) {
        if (entry.getKind() == AvailabilityKind.DAY || entry.getStartTime() == null || entry.getEndTime() == null) {
            return entry;
        }
        ZoneId entryZone = entry.getTimeZone() != null
                ? ZoneId.of(TimeZones.validate(entry.getTimeZone()))
                : viewerZone;
        GetAvailabilityDTO converted = copyEntry(entry);
        if (entry.getKind() == AvailabilityKind.BLOCK) {
            LocalDateTime start = availabilityTimeConverter.convert(
                    entry.getDate(), entry.getStartTime(), entryZone, viewerZone);
            LocalDateTime end = availabilityTimeConverter.convert(
                    entry.getDate(), entry.getEndTime(), entryZone, viewerZone);
            LocalTime startTime = start.toLocalTime();
            LocalTime endTime = end.toLocalTime();
            if (end.toLocalDate().equals(start.toLocalDate()) && !endTime.isAfter(startTime)) {
                List<AvailabilityTimeConverter.Segment> segments = availabilityTimeConverter.splitAtMidnight(
                        entry.getDate(), entry.getStartTime(), entry.getEndTime(), entryZone, viewerZone);
                if (!segments.isEmpty()) {
                    startTime = segments.stream()
                            .map(AvailabilityTimeConverter.Segment::startTime)
                            .min(Comparator.naturalOrder())
                            .orElse(startTime);
                    endTime = segments.stream()
                            .map(AvailabilityTimeConverter.Segment::endTime)
                            .max(Comparator.naturalOrder())
                            .orElse(endTime);
                }
            }
            converted.setDate(start.toLocalDate());
            converted.setStartTime(startTime);
            converted.setEndTime(endTime);
            if (!end.toLocalDate().equals(start.toLocalDate())) {
                converted.setEndDate(end.toLocalDate());
            }
        } else if (entry.getKind() == AvailabilityKind.WEEKLY) {
            LocalDate anchor = LocalDate.now(entryZone)
                    .with(TemporalAdjusters.nextOrSame(DayOfWeek.of(entry.getDayOfWeek())));
            LocalDateTime start = availabilityTimeConverter.convert(
                    anchor, entry.getStartTime(), entryZone, viewerZone);
            LocalDateTime end = availabilityTimeConverter.convert(
                    anchor, entry.getEndTime(), entryZone, viewerZone);
            converted.setDayOfWeek(start.getDayOfWeek().getValue());
            converted.setStartTime(start.toLocalTime());
            converted.setEndTime(end.toLocalTime());
            if (!end.toLocalDate().equals(start.toLocalDate())) {
                converted.setEndDayOfWeek(end.getDayOfWeek().getValue());
            }
        }
        converted.setTimeZone(viewerZone.getId());
        return converted;
    }

    private GetAvailabilityDTO copyEntry(GetAvailabilityDTO entry) {
        GetAvailabilityDTO copy = new GetAvailabilityDTO();
        copy.setId(entry.getId());
        copy.setMemberId(entry.getMemberId());
        copy.setDisplayName(entry.getDisplayName());
        copy.setKind(entry.getKind());
        copy.setStatus(entry.getStatus());
        copy.setDate(entry.getDate());
        copy.setDayOfWeek(entry.getDayOfWeek());
        copy.setStartTime(entry.getStartTime());
        copy.setEndTime(entry.getEndTime());
        copy.setEndDate(entry.getEndDate());
        copy.setEndDayOfWeek(entry.getEndDayOfWeek());
        copy.setTimeZone(entry.getTimeZone());
        return copy;
    }

    private List<GetMemberDTO> fetchGroupMembers(int groupId) {
        String sql = """
                SELECT id, group_id, display_name
                FROM members
                WHERE group_id = :groupId
                ORDER BY display_name ASC, id ASC
                """;

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql,
                new MapSqlParameterSource("groupId", groupId));

        List<GetMemberDTO> members = new ArrayList<>();
        while (rs.next()) {
            GetMemberDTO member = new GetMemberDTO();
            member.setId(rs.getInt("id"));
            member.setGroupId(rs.getInt("group_id"));
            member.setDisplayName(rs.getString("display_name"));
            members.add(member);
        }
        return members;
    }

    @Transactional(rollbackFor = Exception.class)
    public GetAvailabilityDTO create(int groupId, int targetMemberId, SaveAvailabilityDTO dto, ActingMember actor) {
        String memberName = fetchMemberName(groupId, targetMemberId);
        EntryShape shape = validateShape(dto, actor);
        assertEntryLimitNotReached(groupId, targetMemberId);

        int entryId;
        try {
            entryId = insert(groupId, targetMemberId, shape);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "That day already has a whole-day availability entry");
        }

        groupHistoryService.record(
                groupId, actor, GroupHistoryAction.AVAILABILITY_ADDED,
                "Marked " + memberName + " " + describe(shape));

        return findById(groupId, targetMemberId, entryId);
    }

    @Transactional(rollbackFor = Exception.class)
    public GetAvailabilityDTO update(int groupId,
                                     int targetMemberId,
                                     int entryId,
                                     SaveAvailabilityDTO dto,
                                     ActingMember actor) {
        String memberName = fetchMemberName(groupId, targetMemberId);
        EntryShape shape = validateShape(dto, actor);

        try {
            updateRow(groupId, targetMemberId, entryId, shape);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "That day already has a whole-day availability entry");
        }

        groupHistoryService.record(
                groupId, actor, GroupHistoryAction.AVAILABILITY_UPDATED,
                "Updated " + memberName + "'s availability to " + describe(shape));

        return findById(groupId, targetMemberId, entryId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(int groupId, int targetMemberId, int entryId, ActingMember actor) {
        String memberName = fetchMemberName(groupId, targetMemberId);
        EntryShape existing = fetchEntryShape(groupId, targetMemberId, entryId);

        int deleted = namedParameterJdbcTemplate.update("""
                        DELETE FROM member_availability
                        WHERE id = :entryId
                          AND member_id = :memberId
                          AND group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("entryId", entryId)
                        .addValue("memberId", targetMemberId)
                        .addValue("groupId", groupId));

        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Availability entry not found");
        }

        groupHistoryService.record(
                groupId, actor, GroupHistoryAction.AVAILABILITY_REMOVED,
                "Removed " + memberName + "'s availability: " + describe(existing));
    }

    private int insert(int groupId, int memberId, EntryShape shape) {
        String sql = """
                INSERT INTO member_availability
                    (group_id, member_id, kind, status, on_date, day_of_week, start_time, end_time, time_zone)
                VALUES
                    (:groupId, :memberId, :kind, :status, :date, :dayOfWeek, :startTime, :endTime, :timeZone)
                RETURNING id
                """;

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, paramsFor(groupId, memberId, shape));
        if (!rs.next()) {
            throw new RuntimeException("Availability insert returned no row");
        }
        return rs.getInt("id");
    }

    private void updateRow(int groupId, int memberId, int entryId, EntryShape shape) {
        String sql = """
                UPDATE member_availability
                SET kind = :kind,
                    status = :status,
                    on_date = :date,
                    day_of_week = :dayOfWeek,
                    start_time = :startTime,
                    end_time = :endTime,
                    time_zone = :timeZone
                WHERE id = :entryId
                  AND member_id = :memberId
                  AND group_id = :groupId
                """;

        MapSqlParameterSource params = paramsFor(groupId, memberId, shape)
                .addValue("entryId", entryId);

        int updated = namedParameterJdbcTemplate.update(sql, params);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Availability entry not found");
        }
    }

    private MapSqlParameterSource paramsFor(int groupId, int memberId, EntryShape shape) {
        return new MapSqlParameterSource()
                .addValue("groupId", groupId)
                .addValue("memberId", memberId)
                .addValue("kind", shape.kind().name())
                .addValue("status", shape.status().name())
                .addValue("date", shape.date())
                .addValue("dayOfWeek", shape.dayOfWeek())
                .addValue("startTime", shape.startTime())
                .addValue("endTime", shape.endTime())
                .addValue("timeZone", shape.timeZone());
    }

    private EntryShape fetchEntryShape(int groupId, int memberId, int entryId) {
        String sql = """
                SELECT kind, status, on_date, day_of_week, start_time, end_time, time_zone
                FROM member_availability
                WHERE id = :entryId
                  AND member_id = :memberId
                  AND group_id = :groupId
                """;

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql,
                new MapSqlParameterSource()
                        .addValue("entryId", entryId)
                        .addValue("memberId", memberId)
                        .addValue("groupId", groupId));

        if (!rs.next()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Availability entry not found");
        }

        LocalDate date = rs.getDate("on_date") != null ? rs.getDate("on_date").toLocalDate() : null;
        int dayOfWeek = rs.getInt("day_of_week");
        Integer dayOfWeekValue = rs.wasNull() ? null : dayOfWeek;
        LocalTime startTime = rs.getTime("start_time") != null ? rs.getTime("start_time").toLocalTime() : null;
        LocalTime endTime = rs.getTime("end_time") != null ? rs.getTime("end_time").toLocalTime() : null;
        String timeZone = rs.getString("time_zone");

        return new EntryShape(
                AvailabilityKind.valueOf(rs.getString("kind")),
                AvailabilityStatus.valueOf(rs.getString("status")),
                date,
                dayOfWeekValue,
                startTime,
                endTime,
                timeZone);
    }

    private GetAvailabilityDTO findById(int groupId, int memberId, int entryId) {
        String sql = """
                SELECT a.id, a.member_id, m.display_name, a.kind, a.status,
                       a.on_date, a.day_of_week, a.start_time, a.end_time, a.time_zone
                FROM member_availability a
                JOIN members m ON m.id = a.member_id
                WHERE a.id = :entryId
                  AND a.member_id = :memberId
                  AND a.group_id = :groupId
                """;

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql,
                new MapSqlParameterSource()
                        .addValue("entryId", entryId)
                        .addValue("memberId", memberId)
                        .addValue("groupId", groupId));
        if (!rs.next()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Availability entry not found");
        }
        return mapRowToDTO(rs);
    }

    private GetAvailabilityDTO mapRowToDTO(SqlRowSet rs) {
        GetAvailabilityDTO dto = new GetAvailabilityDTO();
        dto.setId(rs.getInt("id"));
        dto.setMemberId(rs.getInt("member_id"));
        dto.setDisplayName(rs.getString("display_name"));
        dto.setKind(AvailabilityKind.valueOf(rs.getString("kind")));
        dto.setStatus(AvailabilityStatus.valueOf(rs.getString("status")));

        java.sql.Date onDate = rs.getDate("on_date");
        dto.setDate(onDate != null ? onDate.toLocalDate() : null);

        int dayOfWeek = rs.getInt("day_of_week");
        dto.setDayOfWeek(rs.wasNull() ? null : dayOfWeek);

        java.sql.Time startTime = rs.getTime("start_time");
        dto.setStartTime(startTime != null ? startTime.toLocalTime() : null);

        java.sql.Time endTime = rs.getTime("end_time");
        dto.setEndTime(endTime != null ? endTime.toLocalTime() : null);

        dto.setTimeZone(rs.getString("time_zone"));

        return dto;
    }

    private String fetchMemberName(int groupId, int memberId) {
        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT display_name
                        FROM members
                        WHERE id = :memberId
                          AND group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("memberId", memberId)
                        .addValue("groupId", groupId));

        if (!rs.next()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Member not found");
        }
        return rs.getString("display_name");
    }

    private void assertEntryLimitNotReached(int groupId, int memberId) {
        Integer count = namedParameterJdbcTemplate.queryForObject("""
                        SELECT count(*)
                        FROM member_availability
                        WHERE group_id = :groupId
                          AND member_id = :memberId
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", groupId)
                        .addValue("memberId", memberId),
                Integer.class);

        if (count != null && count >= MAX_ENTRIES_PER_MEMBER) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A member may have at most " + MAX_ENTRIES_PER_MEMBER + " availability entries");
        }
    }

    private EntryShape validateShape(SaveAvailabilityDTO dto, ActingMember actor) {
        if (dto == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Availability is required");
        }
        if (dto.getKind() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Availability kind is required");
        }

        AvailabilityKind kind = dto.getKind();
        AvailabilityStatus status = dto.getStatus() != null ? dto.getStatus() : AvailabilityStatus.FREE;
        LocalDate date = dto.getDate();
        Integer dayOfWeek = dto.getDayOfWeek();
        LocalTime startTime = dto.getStartTime();
        LocalTime endTime = dto.getEndTime();

        switch (kind) {
            case DAY -> {
                if (date == null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A date is required for a whole-day entry");
                }
                if (dayOfWeek != null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A whole-day entry cannot have a day of week");
                }
                if (startTime != null || endTime != null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A whole-day entry cannot have times");
                }
            }
            case BLOCK -> {
                if (date == null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A date is required for a time block");
                }
                if (dayOfWeek != null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A time block cannot have a day of week");
                }
                if (startTime == null || endTime == null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A time block needs a start and end time");
                }
                if (!endTime.isAfter(startTime)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "End time must be after start time");
                }
            }
            case WEEKLY -> {
                if (date != null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A weekly entry cannot have a date");
                }
                if (dayOfWeek == null || dayOfWeek < 1 || dayOfWeek > 7) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "A weekly entry needs a day of week from 1 to 7");
                }
                boolean hasStart = startTime != null;
                boolean hasEnd = endTime != null;
                if (hasStart != hasEnd) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "A weekly entry needs both times or neither");
                }
                if (hasStart && !endTime.isAfter(startTime)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "End time must be after start time");
                }
            }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported availability kind");
        }

        if (date != null) {
            validateDateRange(date);
        }

        String timeZone = startTime != null ? TimeZones.validate(actor.timeZone()) : null;
        return new EntryShape(kind, status, date, dayOfWeek, startTime, endTime, timeZone);
    }

    private void validateDateRange(LocalDate date) {
        LocalDate today = LocalDate.now();
        if (date.isBefore(today.minusYears(MAX_DATE_YEARS)) || date.isAfter(today.plusYears(MAX_DATE_YEARS))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Date must be within " + MAX_DATE_YEARS + " years of today");
        }
    }

    private String describe(EntryShape shape) {
        String status = shape.status().name().toLowerCase(Locale.ROOT);

        if (shape.kind() == AvailabilityKind.DAY) {
            return status + " on " + shape.date();
        }
        if (shape.kind() == AvailabilityKind.BLOCK) {
            return status + " on " + shape.date() + " from " + formatTime(shape.startTime())
                    + " to " + formatTime(shape.endTime());
        }

        String weekday = DayOfWeek.of(shape.dayOfWeek()).getDisplayName(TextStyle.FULL, Locale.ENGLISH);
        if (shape.startTime() == null) {
            return status + " every " + weekday;
        }
        return status + " every " + weekday + " from " + formatTime(shape.startTime())
                + " to " + formatTime(shape.endTime());
    }

    private String formatTime(LocalTime time) {
        return time.format(TIME_FORMAT);
    }
}

package com.convoke.services;

import com.convoke.models.events.AddEventDateDTO;
import com.convoke.models.events.CastVoteDTO;
import com.convoke.models.events.GetEventDTO;
import com.convoke.models.events.GetEventDateDTO;
import com.convoke.models.events.GetEventDateVoteDTO;
import com.convoke.models.events.GetEventRsvpDTO;
import com.convoke.models.events.SaveEventDTO;
import com.convoke.models.events.SaveRsvpDTO;
import com.convoke.models.events.UpdateEventDTO;
import com.convoke.models.events.VotingConfigDTO;
import com.convoke.models.history.GroupHistoryAction;
import com.convoke.models.members.ActingMember;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
public class EventService {

    public static final int MAX_TITLE_LENGTH = 200;
    public static final int MAX_DESCRIPTION_LENGTH = 2000;
    public static final int MAX_LOCATION_LENGTH = 200;
    public static final int MAX_VOTE_OPTIONS = 6;
    public static final int MIN_VOTE_OPTIONS = 2;
    public static final int MAX_VOTE_OPTION_LENGTH = 40;
    public static final int MAX_CANDIDATE_DATES = 20;
    public static final int MAX_DATE_DAYS_AHEAD = 365;
    public static final int MAX_GUEST_COUNT = 10;
    private static final Set<String> RSVP_STATUSES = Set.of("GOING", "MAYBE", "NOT_GOING");

    private static final String SELECT_COLUMNS = """
            SELECT e.id, e.title, e.description, e.status,
                   e.location, e.all_day, e.start_time, e.end_time, e.time_zone,
                   e.voting_cutoff, e.resolution_mode, e.members_can_add_dates,
                   e.consensus_rule, e.early_end_enabled, e.tie_break,
                   e.confirmed_date_id, e.confirmed_at, e.resolution_method,
                   e.default_date_id, e.created_by, m.display_name, e.created_at,
                   e.cancelled_at, cm.display_name AS cancelled_by_name
            FROM events e
            JOIN members m ON m.id = e.created_by
            LEFT JOIN members cm ON cm.id = e.cancelled_by_member_id
            """;

    private final NamedParameterJdbcTemplate namedParameterJdbcTemplate;
    private final GroupHistoryService groupHistoryService;
    private final EventResolutionService eventResolutionService;

    @Value("${app.events.archive-after-days:7}")
    private int archiveAfterDays = 7;

    record ValidatedEvent(String title, String description, String location,
                          boolean allDay, LocalTime startTime, LocalTime endTime,
                          Instant votingCutoff, List<String> responseOptions,
                          String resolutionMode, boolean membersCanAddDates,
                          String consensusRule, boolean earlyEndEnabled, String tieBreak,
                          List<LocalDate> dates, LocalDate defaultDate) {
    }

    record ValidatedEventDetails(String title, String description, String location,
                                 boolean allDay, LocalTime startTime, LocalTime endTime) {
    }

    record ValidatedVotingConfig(Instant votingCutoff, List<String> responseOptions,
                                 String resolutionMode, boolean membersCanAddDates,
                                 String consensusRule, boolean earlyEndEnabled, String tieBreak) {
    }

    record EventFields(String title, String description, String location,
                       boolean allDay, LocalTime startTime, LocalTime endTime,
                       Instant votingCutoff, String resolutionMode,
                       boolean membersCanAddDates, List<String> responseOptions,
                       String consensusRule, boolean earlyEndEnabled, String tieBreak) {
    }

    record ValidatedRsvp(String status, int guestCount) {
    }

    private record LockedEventUpdate(int id, String status, String title, String description,
                                     String location, boolean allDay, LocalTime startTime,
                                     LocalTime endTime, Instant votingCutoff,
                                     String resolutionMode, boolean membersCanAddDates,
                                     String consensusRule, boolean earlyEndEnabled,
                                     String tieBreak) {
    }

    private record EventVotingState(int id, String status, String title, Instant votingCutoff,
                                    boolean membersCanAddDates) {
    }

    private record VoteOption(int id, String label) {
    }

    public EventService(NamedParameterJdbcTemplate namedParameterJdbcTemplate,
                        GroupHistoryService groupHistoryService,
                        EventResolutionService eventResolutionService) {
        this.namedParameterJdbcTemplate = namedParameterJdbcTemplate;
        this.groupHistoryService = groupHistoryService;
        this.eventResolutionService = eventResolutionService;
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
     * Returns the group's events, newest first. The group comes from the authenticated
     * principal, never from the request.
     */
    @Transactional(rollbackFor = Exception.class)
    public List<GetEventDTO> list(int groupId) {
        List<GetEventDTO> events = loadEventsForList(groupId);
        boolean resolvedAny = false;
        for (GetEventDTO event : events) {
            if (isAutomaticResolutionDue(event)) {
                eventResolutionService.resolveIfDue(groupId, event.getId());
                resolvedAny = true;
            }
        }
        return resolvedAny ? loadEventsForList(groupId) : events;
    }

    private List<GetEventDTO> loadEventsForList(int groupId) {
        String sql = SELECT_COLUMNS + """
                WHERE e.group_id = :groupId
                ORDER BY e.created_at DESC, e.id DESC
                """;

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql,
                new MapSqlParameterSource("groupId", groupId));

        List<GetEventDTO> events = new ArrayList<>();
        while (rs.next()) {
            events.add(mapRowToDTO(rs));
        }
        loadVoteOptionsForList(events);
        loadDatesForList(events);
        loadRsvpsForList(events);
        applyLeadingDates(events, groupId);
        return events;
    }

    /**
     * Returns one event scoped to the group. Another group's event id is reported as
     * 404 so it does not reveal that the event exists elsewhere.
     */
    @Transactional(rollbackFor = Exception.class)
    public GetEventDTO get(int groupId, int eventId) {
        GetEventDTO event = findById(groupId, eventId);
        if (isAutomaticResolutionDue(event)) {
            eventResolutionService.resolveIfDue(groupId, eventId);
            event = findById(groupId, eventId);
        }
        return event;
    }

    private boolean isAutomaticResolutionDue(GetEventDTO event) {
        return "PROPOSED".equals(event.getStatus())
                && event.getVotingConfig() != null
                && "AUTOMATIC".equals(event.getVotingConfig().getResolutionMode())
                && event.getVotingConfig().getVotingCutoff() != null
                && !event.getVotingConfig().getVotingCutoff().isAfter(Instant.now());
    }

    @Transactional(rollbackFor = Exception.class)
    public GetEventDTO create(int groupId, ActingMember actor, SaveEventDTO dto) {
        ValidatedEvent event = validate(dto);

        boolean confirmed = event.dates().size() == 1;
        int eventId = insert(groupId, actor, event, confirmed);

        Map<LocalDate, Integer> dateIds = insertDates(eventId, actor.memberId(), event.dates());
        if (confirmed) {
            int confirmedDateId = dateIds.get(event.dates().get(0));
            namedParameterJdbcTemplate.update("""
                            UPDATE events
                            SET confirmed_date_id = :confirmedDateId,
                                confirmed_at = now(),
                                resolution_method = 'SINGLE_DATE'
                            WHERE id = :eventId
                              AND group_id = :groupId
                            """,
                    new MapSqlParameterSource()
                            .addValue("confirmedDateId", confirmedDateId)
                            .addValue("eventId", eventId)
                            .addValue("groupId", groupId));
        } else if (event.defaultDate() != null) {
            int defaultDateId = dateIds.get(event.defaultDate());
            namedParameterJdbcTemplate.update("""
                            UPDATE events
                            SET default_date_id = :defaultDateId
                            WHERE id = :eventId
                              AND group_id = :groupId
                            """,
                    new MapSqlParameterSource()
                            .addValue("defaultDateId", defaultDateId)
                            .addValue("eventId", eventId)
                            .addValue("groupId", groupId));
        }

        if (event.votingCutoff() != null) {
            insertVoteOptions(eventId, event.responseOptions());
        }

        groupHistoryService.record(
                groupId, actor, GroupHistoryAction.EVENT_CREATED, event.title());
        if (confirmed) {
            LocalDate confirmedDate = event.dates().get(0);
            groupHistoryService.record(
                    groupId, actor, GroupHistoryAction.EVENT_DATE_CONFIRMED,
                    ResolutionRules.confirmationDetails(
                            confirmedDate, ResolutionRules.Method.SINGLE_DATE));
        }

        return findById(groupId, eventId);
    }

    @Transactional(rollbackFor = Exception.class)
    public GetEventDTO addDate(int groupId, int eventId, ActingMember actor, AddEventDateDTO dto) {
        LocalDate date = validateCandidateDate(dto != null ? dto.getDate() : null);
        EventVotingState event = fetchEventVotingState(groupId, eventId, true);

        if ("CANCELLED".equals(event.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Event is cancelled");
        }
        if (!"PROPOSED".equals(event.status()) || event.votingCutoff() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Voting is not open for this event");
        }
        if (!event.votingCutoff().isAfter(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Voting has closed for this event");
        }
        if (!event.membersCanAddDates()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Members cannot add dates to this event");
        }

        Integer dateCount = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM event_dates WHERE event_id = :eventId",
                new MapSqlParameterSource("eventId", eventId),
                Integer.class);
        if (dateCount != null && dateCount >= MAX_CANDIDATE_DATES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "An event may have at most " + MAX_CANDIDATE_DATES + " candidate dates");
        }

        try {
            namedParameterJdbcTemplate.update("""
                            INSERT INTO event_dates (event_id, proposed_date, added_by_member_id)
                            VALUES (:eventId, :date, :memberId)
                            """,
                    new MapSqlParameterSource()
                            .addValue("eventId", eventId)
                            .addValue("date", date)
                            .addValue("memberId", actor.memberId()));
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "That date is already a candidate date");
        }

        groupHistoryService.record(
                groupId, actor, GroupHistoryAction.EVENT_DATE_ADDED, date.toString());

        return findById(groupId, eventId);
    }

    @Transactional(rollbackFor = Exception.class)
    public GetEventDTO castVote(int groupId, int eventId, int dateId,
                                ActingMember actor, CastVoteDTO dto) {
        Integer optionId = dto != null ? dto.getOptionId() : null;
        if (optionId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "An option is required");
        }

        EventVotingState event = fetchEventVotingState(groupId, eventId, true);
        if ("CANCELLED".equals(event.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Event is cancelled");
        }
        if (!"PROPOSED".equals(event.status()) || event.votingCutoff() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Voting is not open for this event");
        }
        if (!event.votingCutoff().isAfter(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Voting has closed for this event");
        }

        SqlRowSet dateRs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT d.id
                        FROM event_dates d
                        JOIN events e ON e.id = d.event_id
                        WHERE d.id = :dateId
                          AND d.event_id = :eventId
                          AND e.group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("dateId", dateId)
                        .addValue("eventId", eventId)
                        .addValue("groupId", groupId));
        if (!dateRs.next()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Event date not found");
        }

        SqlRowSet optionRs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT o.id, o.label
                        FROM event_vote_options o
                        JOIN events e ON e.id = o.event_id
                        WHERE o.id = :optionId
                          AND o.event_id = :eventId
                          AND e.group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("optionId", optionId)
                        .addValue("eventId", eventId)
                        .addValue("groupId", groupId));
        if (!optionRs.next()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid vote option");
        }
        String optionLabel = optionRs.getString("label");

        SqlRowSet existing = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT option_id
                        FROM event_date_votes
                        WHERE event_date_id = :dateId
                          AND member_id = :memberId
                        """,
                new MapSqlParameterSource()
                        .addValue("dateId", dateId)
                        .addValue("memberId", actor.memberId()));
        boolean voteChanged = true;
        if (existing.next()) {
            voteChanged = existing.getInt("option_id") != optionId;
        }

        namedParameterJdbcTemplate.update("""
                        INSERT INTO event_date_votes (event_date_id, member_id, option_id)
                        VALUES (:dateId, :memberId, :optionId)
                        ON CONFLICT (event_date_id, member_id)
                        DO UPDATE SET option_id = EXCLUDED.option_id
                        """,
                new MapSqlParameterSource()
                        .addValue("dateId", dateId)
                        .addValue("memberId", actor.memberId())
                        .addValue("optionId", optionId));

        if (voteChanged) {
            groupHistoryService.record(
                    groupId, actor, GroupHistoryAction.EVENT_VOTE_CAST, optionLabel);
        }

        eventResolutionService.resolveEarlyEnd(groupId, eventId, actor);

        return findById(groupId, eventId);
    }

    @Transactional(rollbackFor = Exception.class)
    public GetEventDTO setRsvp(int groupId, int eventId, ActingMember actor, SaveRsvpDTO dto) {
        ValidatedRsvp rsvp = validateRsvp(dto);

        SqlRowSet eventRs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT e.id, e.title, e.status
                        FROM events e
                        WHERE e.id = :eventId
                          AND e.group_id = :groupId
                        FOR UPDATE
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("groupId", groupId));
        if (!eventRs.next()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found");
        }
        String eventTitle = eventRs.getString("title");
        String eventStatus = eventRs.getString("status");
        if ("CANCELLED".equals(eventStatus)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Event is cancelled");
        }
        if (!"CONFIRMED".equals(eventStatus)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "RSVPs open once the date is confirmed");
        }

        SqlRowSet existing = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT status, guest_count
                        FROM event_rsvps
                        WHERE event_id = :eventId
                          AND member_id = :memberId
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("memberId", actor.memberId()));
        boolean changed = true;
        if (existing.next()) {
            changed = !rsvp.status().equals(existing.getString("status"))
                    || rsvp.guestCount() != existing.getInt("guest_count");
        }

        namedParameterJdbcTemplate.update("""
                        INSERT INTO event_rsvps (event_id, member_id, status, guest_count, updated_at)
                        VALUES (:eventId, :memberId, :status, :guestCount, now())
                        ON CONFLICT (event_id, member_id)
                        DO UPDATE SET status = EXCLUDED.status,
                                      guest_count = EXCLUDED.guest_count,
                                      updated_at = now()
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("memberId", actor.memberId())
                        .addValue("status", rsvp.status())
                        .addValue("guestCount", rsvp.guestCount()));

        if (changed) {
            String guestLabel = rsvp.guestCount() == 1 ? "guest" : "guests";
            groupHistoryService.record(
                    groupId, actor, GroupHistoryAction.EVENT_RSVP_SET,
                    eventTitle + ": " + rsvp.status() + ", " + rsvp.guestCount() + " " + guestLabel);
        }

        return findById(groupId, eventId);
    }

    @Transactional(rollbackFor = Exception.class)
    public GetEventDTO confirmDate(int groupId, int eventId, Integer dateId, ActingMember actor) {
        if (dateId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A date is required");
        }

        SqlRowSet eventRs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT e.status, e.created_by, e.resolution_mode
                        FROM events e
                        WHERE e.id = :eventId
                          AND e.group_id = :groupId
                        FOR UPDATE
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("groupId", groupId));
        if (!eventRs.next()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found");
        }
        if ("CANCELLED".equals(eventRs.getString("status"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Event is cancelled");
        }
        if (!"PROPOSED".equals(eventRs.getString("status"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Event is already confirmed");
        }
        if (eventRs.getInt("created_by") != actor.memberId()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only the proposer can confirm a date");
        }
        if (!"MANUAL".equals(eventRs.getString("resolution_mode"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This event resolves automatically");
        }

        SqlRowSet dateRs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT d.proposed_date
                        FROM event_dates d
                        JOIN events e ON e.id = d.event_id
                        WHERE d.id = :dateId
                          AND d.event_id = :eventId
                          AND e.group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("dateId", dateId)
                        .addValue("eventId", eventId)
                        .addValue("groupId", groupId));
        if (!dateRs.next()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Event date not found");
        }
        LocalDate confirmedDate = dateRs.getDate("proposed_date").toLocalDate();

        namedParameterJdbcTemplate.update("""
                        UPDATE events
                        SET status = 'CONFIRMED',
                            confirmed_date_id = :dateId,
                            confirmed_at = now(),
                            resolution_method = 'MANUAL'
                        WHERE id = :eventId
                          AND group_id = :groupId
                          AND status = 'PROPOSED'
                        """,
                new MapSqlParameterSource()
                        .addValue("dateId", dateId)
                        .addValue("eventId", eventId)
                        .addValue("groupId", groupId));

        groupHistoryService.record(
                groupId, actor, GroupHistoryAction.EVENT_DATE_CONFIRMED,
                ResolutionRules.confirmationDetails(confirmedDate, ResolutionRules.Method.MANUAL));

        return findById(groupId, eventId);
    }

    @Transactional(rollbackFor = Exception.class)
    public GetEventDTO update(int groupId, ActingMember actor, int eventId, UpdateEventDTO dto) {
        if (dto == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Event details are required");
        }

        LockedEventUpdate locked = lockEventForUpdate(groupId, eventId);
        if ("CANCELLED".equals(locked.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Event is cancelled");
        }

        ValidatedEventDetails details = validateDetails(dto.getTitle(), dto.getDescription(),
                dto.getLocation(), dto.getAllDay(), dto.getStartTime(), dto.getEndTime());

        boolean confirmed = "CONFIRMED".equals(locked.status());
        ValidatedVotingConfig config;
        List<String> oldOptions;
        if (confirmed) {
            if (dto.getVotingConfig() != null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Voting settings are read-only for a confirmed event");
            }
            config = new ValidatedVotingConfig(locked.votingCutoff(), List.of(),
                    locked.resolutionMode(), locked.membersCanAddDates(),
                    locked.consensusRule(), locked.earlyEndEnabled(), locked.tieBreak());
            oldOptions = List.of();
        } else {
            if (dto.getVotingConfig() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "A proposed event requires voting settings");
            }
            config = validateVotingConfig(dto.getVotingConfig(), locked.votingCutoff());
            oldOptions = new ArrayList<>();
            for (VoteOption option : loadVoteOptions(eventId)) {
                oldOptions.add(option.label());
            }
        }

        EventFields before = new EventFields(locked.title(), locked.description(),
                locked.location(), locked.allDay(), locked.startTime(), locked.endTime(),
                locked.votingCutoff(), locked.resolutionMode(), locked.membersCanAddDates(),
                oldOptions, locked.consensusRule(), locked.earlyEndEnabled(), locked.tieBreak());
        EventFields after = confirmed
                ? new EventFields(details.title(), details.description(), details.location(),
                        details.allDay(), details.startTime(), details.endTime(),
                        locked.votingCutoff(), locked.resolutionMode(),
                        locked.membersCanAddDates(), oldOptions,
                        locked.consensusRule(), locked.earlyEndEnabled(), locked.tieBreak())
                : new EventFields(details.title(), details.description(), details.location(),
                        details.allDay(), details.startTime(), details.endTime(),
                        config.votingCutoff(), config.resolutionMode(),
                        config.membersCanAddDates(), config.responseOptions(),
                        config.consensusRule(), config.earlyEndEnabled(), config.tieBreak());

        String changes = describeChanges(before, after);
        if (changes.isEmpty()) {
            return findById(groupId, eventId);
        }

        boolean optionsChanged = !Objects.equals(before.responseOptions(), after.responseOptions());
        int voteCount = 0;
        if (optionsChanged) {
            voteCount = countVotes(eventId);
            if (voteCount > 0 && !dto.isAcknowledgeVoteReset()) {
                throw new VoteResetRequiredException(voteCount);
            }
        }

        namedParameterJdbcTemplate.update("""
                        UPDATE events
                        SET title = :title,
                            description = :description,
                            location = :location,
                            all_day = :allDay,
                            start_time = :startTime,
                            end_time = :endTime,
                            time_zone = CASE WHEN :allDay THEN NULL
                                ELSE COALESCE(time_zone, :actorTimeZone) END,
                            voting_cutoff = :votingCutoff,
                            resolution_mode = :resolutionMode,
                            members_can_add_dates = :membersCanAddDates,
                            consensus_rule = :consensusRule,
                            early_end_enabled = :earlyEndEnabled,
                            tie_break = :tieBreak,
                            updated_at = now()
                        WHERE id = :eventId
                          AND group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("groupId", groupId)
                        .addValue("title", after.title())
                        .addValue("description", after.description())
                        .addValue("location", after.location())
                        .addValue("allDay", after.allDay())
                        .addValue("startTime", after.startTime())
                        .addValue("endTime", after.endTime())
                        .addValue("actorTimeZone", actor.timeZone())
                        .addValue("votingCutoff", after.votingCutoff() != null
                                ? OffsetDateTime.ofInstant(after.votingCutoff(), ZoneOffset.UTC) : null)
                        .addValue("resolutionMode", after.resolutionMode())
                        .addValue("membersCanAddDates", after.membersCanAddDates())
                        .addValue("consensusRule", after.consensusRule())
                        .addValue("earlyEndEnabled", after.earlyEndEnabled())
                        .addValue("tieBreak", after.tieBreak()));

        if (optionsChanged) {
            if (voteCount > 0) {
                namedParameterJdbcTemplate.update("""
                                DELETE FROM event_date_votes
                                WHERE event_date_id IN (
                                    SELECT d.id
                                    FROM event_dates d
                                    WHERE d.event_id = :eventId
                                )
                                """,
                        new MapSqlParameterSource("eventId", eventId));
            }
            namedParameterJdbcTemplate.update(
                    "DELETE FROM event_vote_options WHERE event_id = :eventId",
                    new MapSqlParameterSource("eventId", eventId));
            insertVoteOptions(eventId, after.responseOptions());
        }

        groupHistoryService.record(groupId, actor, GroupHistoryAction.EVENT_UPDATED, changes);
        if (optionsChanged && voteCount > 0) {
            groupHistoryService.record(groupId, actor, GroupHistoryAction.EVENT_VOTES_RESET,
                    voteCount + (voteCount == 1 ? " vote" : " votes"));
        }

        if (!confirmed) {
            eventResolutionService.resolveEarlyEnd(groupId, eventId, actor);
        }

        return findById(groupId, eventId);
    }

    private LockedEventUpdate lockEventForUpdate(int groupId, int eventId) {
        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT e.id, e.status, e.title, e.description, e.location,
                               e.all_day, e.start_time, e.end_time, e.voting_cutoff,
                               e.resolution_mode, e.members_can_add_dates,
                               e.consensus_rule, e.early_end_enabled, e.tie_break
                        FROM events e
                        WHERE e.id = :eventId
                          AND e.group_id = :groupId
                        FOR UPDATE
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("groupId", groupId));
        if (!rs.next()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found");
        }
        Instant cutoff = rs.getTimestamp("voting_cutoff") != null
                ? rs.getTimestamp("voting_cutoff").toInstant() : null;
        return new LockedEventUpdate(
                rs.getInt("id"),
                rs.getString("status"),
                rs.getString("title"),
                rs.getString("description"),
                rs.getString("location"),
                rs.getBoolean("all_day"),
                rs.getTime("start_time") != null ? rs.getTime("start_time").toLocalTime() : null,
                rs.getTime("end_time") != null ? rs.getTime("end_time").toLocalTime() : null,
                cutoff,
                rs.getString("resolution_mode"),
                rs.getBoolean("members_can_add_dates"),
                rs.getString("consensus_rule"),
                rs.getBoolean("early_end_enabled"),
                rs.getString("tie_break"));
    }

    private int countVotes(int eventId) {
        Integer count = namedParameterJdbcTemplate.queryForObject("""
                        SELECT count(*)
                        FROM event_date_votes v
                        JOIN event_dates d ON d.id = v.event_date_id
                        WHERE d.event_id = :eventId
                        """,
                new MapSqlParameterSource("eventId", eventId),
                Integer.class);
        return count != null ? count : 0;
    }

    static String describeChanges(EventFields before, EventFields after) {
        List<String> changes = new ArrayList<>();
        if (!Objects.equals(before.title(), after.title())) {
            changes.add("title \"" + before.title() + "\" -> \"" + after.title() + "\"");
        }
        if (!Objects.equals(before.description(), after.description())) {
            changes.add("description");
        }
        if (!Objects.equals(before.location(), after.location())) {
            changes.add("location");
        }
        if (before.allDay() != after.allDay()
                || !Objects.equals(before.startTime(), after.startTime())
                || !Objects.equals(before.endTime(), after.endTime())) {
            changes.add("time");
        }
        if (!Objects.equals(before.votingCutoff(), after.votingCutoff())) {
            changes.add("voting cutoff");
        }
        if (!Objects.equals(before.responseOptions(), after.responseOptions())) {
            changes.add("response options");
        }
        if (!Objects.equals(before.resolutionMode(), after.resolutionMode())) {
            changes.add("resolution mode");
        }
        if (!Objects.equals(before.consensusRule(), after.consensusRule())) {
            changes.add("consensus rule \"" + consensusRuleLabel(before.consensusRule())
                    + "\" -> \"" + consensusRuleLabel(after.consensusRule()) + "\"");
        }
        if (before.earlyEndEnabled() != after.earlyEndEnabled()) {
            changes.add("early end " + onOffLabel(before.earlyEndEnabled())
                    + " -> " + onOffLabel(after.earlyEndEnabled()));
        }
        if (!Objects.equals(before.tieBreak(), after.tieBreak())) {
            changes.add("tie-break \"" + tieBreakLabel(before.tieBreak())
                    + "\" -> \"" + tieBreakLabel(after.tieBreak()) + "\"");
        }
        if (before.membersCanAddDates() != after.membersCanAddDates()) {
            changes.add("members can add dates");
        }
        return String.join("; ", changes);
    }

    private static String consensusRuleLabel(String value) {
        if ("MOST_VOTES".equals(value)) {
            return "Most votes";
        }
        if ("ALL_YES".equals(value)) {
            return "Everyone says yes";
        }
        return value;
    }

    private static String onOffLabel(boolean value) {
        return value ? "on" : "off";
    }

    private static String tieBreakLabel(String value) {
        if ("EARLIEST".equals(value)) {
            return "Earliest date";
        }
        if ("LATEST".equals(value)) {
            return "Latest date";
        }
        return value;
    }

    @Transactional(rollbackFor = Exception.class)
    public GetEventDTO cancel(int groupId, ActingMember actor, int eventId) {
        EventVotingState event = fetchEventVotingState(groupId, eventId, true);
        if ("CANCELLED".equals(event.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Event is already cancelled");
        }

        namedParameterJdbcTemplate.update("""
                        UPDATE events
                        SET status = 'CANCELLED',
                            cancelled_at = now(),
                            cancelled_by_member_id = :memberId,
                            updated_at = now()
                        WHERE id = :eventId
                          AND group_id = :groupId
                          AND status <> 'CANCELLED'
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("groupId", groupId)
                        .addValue("memberId", actor.memberId()));

        groupHistoryService.record(
                groupId, actor, GroupHistoryAction.EVENT_CANCELLED, event.title());

        return findById(groupId, eventId);
    }

    private EventVotingState fetchEventVotingState(int groupId, int eventId, boolean forUpdate) {
        String sql = """
                SELECT e.id, e.status, e.title, e.voting_cutoff, e.members_can_add_dates
                FROM events e
                WHERE e.id = :eventId
                  AND e.group_id = :groupId
                """ + (forUpdate ? " FOR UPDATE" : "");

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("groupId", groupId));
        if (!rs.next()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found");
        }
        return new EventVotingState(
                rs.getInt("id"),
                rs.getString("status"),
                rs.getString("title"),
                rs.getTimestamp("voting_cutoff") != null
                        ? rs.getTimestamp("voting_cutoff").toInstant() : null,
                rs.getBoolean("members_can_add_dates"));
    }

    private int insert(int groupId, ActingMember actor, ValidatedEvent event, boolean confirmed) {
        String sql = """
                INSERT INTO events (group_id, created_by, title, description, status,
                                    location, all_day, start_time, end_time,
                                    time_zone, voting_cutoff, resolution_mode,
                                    members_can_add_dates, consensus_rule,
                                    early_end_enabled, tie_break)
                VALUES (:groupId, :createdById, :title, :description, :status,
                        :location, :allDay, :startTime, :endTime,
                        :timeZone, :votingCutoff, :resolutionMode,
                        :membersCanAddDates, :consensusRule,
                        :earlyEndEnabled, :tieBreak)
                RETURNING id
                """;

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql,
                new MapSqlParameterSource()
                        .addValue("groupId", groupId)
                        .addValue("createdById", actor.memberId())
                        .addValue("title", event.title())
                        .addValue("description", event.description())
                        .addValue("status", confirmed ? "CONFIRMED" : "PROPOSED")
                        .addValue("location", event.location())
                        .addValue("allDay", event.allDay())
                        .addValue("startTime", event.startTime())
                        .addValue("endTime", event.endTime())
                        .addValue("timeZone", event.allDay() ? null : actor.timeZone())
                        .addValue("votingCutoff", event.votingCutoff() != null
                                ? OffsetDateTime.ofInstant(event.votingCutoff(), ZoneOffset.UTC) : null)
                        .addValue("resolutionMode", event.resolutionMode())
                        .addValue("membersCanAddDates", event.membersCanAddDates())
                        .addValue("consensusRule", event.consensusRule())
                        .addValue("earlyEndEnabled", event.earlyEndEnabled())
                        .addValue("tieBreak", event.tieBreak()));

        if (!rs.next()) {
            throw new RuntimeException("Event insert returned no row");
        }
        return rs.getInt("id");
    }

    private Map<LocalDate, Integer> insertDates(int eventId, int memberId, List<LocalDate> dates) {
        Map<LocalDate, Integer> dateIds = new HashMap<>();
        for (LocalDate date : dates) {
            try {
                SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                                INSERT INTO event_dates (event_id, proposed_date, added_by_member_id)
                                VALUES (:eventId, :date, :memberId)
                                RETURNING id
                                """,
                        new MapSqlParameterSource()
                                .addValue("eventId", eventId)
                                .addValue("date", date)
                                .addValue("memberId", memberId));
                if (!rs.next()) {
                    throw new RuntimeException("Event date insert returned no row");
                }
                dateIds.put(date, rs.getInt("id"));
            } catch (DuplicateKeyException e) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "That date is already a candidate date");
            }
        }
        return dateIds;
    }

    private void insertVoteOptions(int eventId, List<String> options) {
        String sql = """
                INSERT INTO event_vote_options (event_id, label, position)
                VALUES (:eventId, :label, :position)
                """;

        for (int position = 0; position < options.size(); position++) {
            namedParameterJdbcTemplate.update(sql, new MapSqlParameterSource()
                    .addValue("eventId", eventId)
                    .addValue("label", options.get(position))
                    .addValue("position", position));
        }
    }

    private GetEventDTO findById(int groupId, int eventId) {
        String sql = SELECT_COLUMNS + """
                WHERE e.id = :eventId
                  AND e.group_id = :groupId
                """;

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("groupId", groupId));

        if (!rs.next()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found");
        }
        GetEventDTO event = mapRowToDTO(rs);
        if (event.getVotingConfig() != null) {
            applyVoteOptions(event.getVotingConfig(), loadVoteOptions(eventId));
        }
        event.setDates(loadDates(eventId, true));
        event.setRsvps(loadRsvps(eventId));
        applyLeadingDate(event, groupId);
        return event;
    }

    private List<VoteOption> loadVoteOptions(int eventId) {
        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT id, label
                        FROM event_vote_options
                        WHERE event_id = :eventId
                        ORDER BY position
                        """,
                new MapSqlParameterSource("eventId", eventId));

        List<VoteOption> options = new ArrayList<>();
        while (rs.next()) {
            options.add(new VoteOption(rs.getInt("id"), rs.getString("label")));
        }
        return options;
    }

    private void applyVoteOptions(VotingConfigDTO config, List<VoteOption> options) {
        List<String> labels = new ArrayList<>();
        List<Integer> ids = new ArrayList<>();
        for (VoteOption option : options) {
            ids.add(option.id());
            labels.add(option.label());
        }
        config.setResponseOptions(labels);
        config.setResponseOptionIds(ids);
    }

    private void loadVoteOptionsForList(List<GetEventDTO> events) {
        List<Integer> eventIds = new ArrayList<>();
        for (GetEventDTO event : events) {
            if (event.getVotingConfig() != null) {
                eventIds.add(event.getId());
            }
        }
        if (eventIds.isEmpty()) {
            return;
        }

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT event_id, id, label
                        FROM event_vote_options
                        WHERE event_id IN (:eventIds)
                        ORDER BY event_id, position
                        """,
                new MapSqlParameterSource("eventIds", eventIds));

        Map<Integer, List<VoteOption>> optionsByEvent = new HashMap<>();
        while (rs.next()) {
            optionsByEvent
                    .computeIfAbsent(rs.getInt("event_id"), id -> new ArrayList<>())
                    .add(new VoteOption(rs.getInt("id"), rs.getString("label")));
        }
        for (GetEventDTO event : events) {
            if (event.getVotingConfig() != null) {
                applyVoteOptions(event.getVotingConfig(),
                        optionsByEvent.getOrDefault(event.getId(), new ArrayList<>()));
            }
        }
    }

    private List<GetEventDateDTO> loadDates(int eventId, boolean includeVotes) {
        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT d.id, d.proposed_date, m.display_name AS added_by_name
                        FROM event_dates d
                        LEFT JOIN members m ON m.id = d.added_by_member_id
                        WHERE d.event_id = :eventId
                        ORDER BY d.proposed_date ASC, d.id ASC
                        """,
                new MapSqlParameterSource("eventId", eventId));

        List<GetEventDateDTO> dates = new ArrayList<>();
        Map<Integer, GetEventDateDTO> byId = new HashMap<>();
        while (rs.next()) {
            GetEventDateDTO date = new GetEventDateDTO();
            date.setId(rs.getInt("id"));
            date.setDate(rs.getDate("proposed_date").toLocalDate());
            date.setAddedByName(rs.getString("added_by_name"));
            if (includeVotes) {
                date.setVotes(new ArrayList<>());
                byId.put(date.getId(), date);
            }
            dates.add(date);
        }
        if (!includeVotes || dates.isEmpty()) {
            return dates;
        }

        SqlRowSet votes = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT v.event_date_id, v.member_id, m.display_name, v.option_id
                        FROM event_date_votes v
                        JOIN event_dates d ON d.id = v.event_date_id
                        JOIN members m ON m.id = v.member_id
                        WHERE d.event_id = :eventId
                        ORDER BY v.member_id ASC, v.id ASC
                        """,
                new MapSqlParameterSource("eventId", eventId));

        while (votes.next()) {
            GetEventDateDTO date = byId.get(votes.getInt("event_date_id"));
            if (date == null) {
                continue;
            }
            GetEventDateVoteDTO vote = new GetEventDateVoteDTO();
            vote.setMemberId(votes.getInt("member_id"));
            vote.setMemberName(votes.getString("display_name"));
            vote.setOptionId(votes.getInt("option_id"));
            date.getVotes().add(vote);
        }
        return dates;
    }

    private void loadDatesForList(List<GetEventDTO> events) {
        if (events.isEmpty()) {
            return;
        }
        List<Integer> eventIds = new ArrayList<>();
        for (GetEventDTO event : events) {
            eventIds.add(event.getId());
        }

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT d.event_id, d.id, d.proposed_date, m.display_name AS added_by_name
                        FROM event_dates d
                        LEFT JOIN members m ON m.id = d.added_by_member_id
                        WHERE d.event_id IN (:eventIds)
                        ORDER BY d.event_id, d.proposed_date ASC, d.id ASC
                        """,
                new MapSqlParameterSource("eventIds", eventIds));

        Map<Integer, List<GetEventDateDTO>> datesByEvent = new HashMap<>();
        while (rs.next()) {
            GetEventDateDTO date = new GetEventDateDTO();
            date.setId(rs.getInt("id"));
            date.setDate(rs.getDate("proposed_date").toLocalDate());
            date.setAddedByName(rs.getString("added_by_name"));
            datesByEvent
                    .computeIfAbsent(rs.getInt("event_id"), id -> new ArrayList<>())
                    .add(date);
        }
        for (GetEventDTO event : events) {
            event.setDates(datesByEvent.getOrDefault(event.getId(), new ArrayList<>()));
        }
    }

    private void loadRsvpsForList(List<GetEventDTO> events) {
        if (events.isEmpty()) {
            return;
        }
        List<Integer> eventIds = new ArrayList<>();
        for (GetEventDTO event : events) {
            eventIds.add(event.getId());
        }

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT r.event_id, r.member_id, m.display_name, r.status, r.guest_count
                        FROM event_rsvps r
                        JOIN members m ON m.id = r.member_id
                        WHERE r.event_id IN (:eventIds)
                        ORDER BY r.event_id, lower(m.display_name) ASC, m.id ASC
                        """,
                new MapSqlParameterSource("eventIds", eventIds));

        Map<Integer, List<GetEventRsvpDTO>> rsvpsByEvent = new HashMap<>();
        while (rs.next()) {
            GetEventRsvpDTO rsvp = new GetEventRsvpDTO();
            rsvp.setMemberId(rs.getInt("member_id"));
            rsvp.setMemberName(rs.getString("display_name"));
            rsvp.setStatus(rs.getString("status"));
            rsvp.setGuestCount(rs.getInt("guest_count"));
            rsvpsByEvent
                    .computeIfAbsent(rs.getInt("event_id"), id -> new ArrayList<>())
                    .add(rsvp);
        }
        for (GetEventDTO event : events) {
            event.setRsvps(rsvpsByEvent.getOrDefault(event.getId(), new ArrayList<>()));
        }
    }

    private List<GetEventRsvpDTO> loadRsvps(int eventId) {
        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT r.member_id, m.display_name, r.status, r.guest_count
                        FROM event_rsvps r
                        JOIN members m ON m.id = r.member_id
                        WHERE r.event_id = :eventId
                        ORDER BY lower(m.display_name) ASC, m.id ASC
                        """,
                new MapSqlParameterSource("eventId", eventId));

        List<GetEventRsvpDTO> rsvps = new ArrayList<>();
        while (rs.next()) {
            GetEventRsvpDTO rsvp = new GetEventRsvpDTO();
            rsvp.setMemberId(rs.getInt("member_id"));
            rsvp.setMemberName(rs.getString("display_name"));
            rsvp.setStatus(rs.getString("status"));
            rsvp.setGuestCount(rs.getInt("guest_count"));
            rsvps.add(rsvp);
        }
        return rsvps;
    }

    private void applyLeadingDate(GetEventDTO event, int groupId) {
        if (!needsLeadingDate(event)) {
            return;
        }
        Map<Integer, Integer> affirmativeCounts = loadAffirmativeCounts(event.getId());
        if (affirmativeCounts.isEmpty()) {
            return;
        }
        int memberCount = loadMemberCount(groupId);
        ResolutionRules.leadingDate(candidateDates(event.getDates()), affirmativeCounts,
                        memberCount, settingsFrom(event.getVotingConfig()))
                .ifPresent(event::setLeadingDateId);
    }

    private void applyLeadingDates(List<GetEventDTO> events, int groupId) {
        List<GetEventDTO> manualProposed = new ArrayList<>();
        for (GetEventDTO event : events) {
            if (needsLeadingDate(event)) {
                manualProposed.add(event);
            }
        }
        if (manualProposed.isEmpty()) {
            return;
        }

        List<Integer> eventIds = new ArrayList<>();
        for (GetEventDTO event : manualProposed) {
            eventIds.add(event.getId());
        }
        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT d.event_id, v.event_date_id, count(*) AS affirmative_count
                        FROM event_date_votes v
                        JOIN event_dates d ON d.id = v.event_date_id
                        JOIN event_vote_options o ON o.id = v.option_id
                        WHERE d.event_id IN (:eventIds)
                          AND o.position = :affirmativePosition
                        GROUP BY d.event_id, v.event_date_id
                        """,
                new MapSqlParameterSource()
                        .addValue("eventIds", eventIds)
                        .addValue("affirmativePosition", ResolutionRules.affirmativePosition()));

        Map<Integer, Map<Integer, Integer>> countsByEvent = new HashMap<>();
        while (rs.next()) {
            countsByEvent
                    .computeIfAbsent(rs.getInt("event_id"), id -> new HashMap<>())
                    .put(rs.getInt("event_date_id"), rs.getInt("affirmative_count"));
        }
        if (countsByEvent.isEmpty()) {
            return;
        }

        int memberCount = loadMemberCount(groupId);
        for (GetEventDTO event : manualProposed) {
            Map<Integer, Integer> counts = countsByEvent.get(event.getId());
            if (counts == null || counts.isEmpty()) {
                continue;
            }
            ResolutionRules.leadingDate(candidateDates(event.getDates()), counts,
                            memberCount, settingsFrom(event.getVotingConfig()))
                    .ifPresent(event::setLeadingDateId);
        }
    }

    private boolean needsLeadingDate(GetEventDTO event) {
        return "PROPOSED".equals(event.getStatus())
                && event.getVotingConfig() != null
                && "MANUAL".equals(event.getVotingConfig().getResolutionMode());
    }

    private List<ResolutionRules.CandidateDate> candidateDates(List<GetEventDateDTO> dates) {
        List<ResolutionRules.CandidateDate> candidates = new ArrayList<>();
        if (dates == null) {
            return candidates;
        }
        for (GetEventDateDTO date : dates) {
            candidates.add(new ResolutionRules.CandidateDate(date.getId(), date.getDate()));
        }
        return candidates;
    }

    private ResolutionRules.Settings settingsFrom(VotingConfigDTO config) {
        return new ResolutionRules.Settings(
                ResolutionRules.ConsensusRule.valueOf(config.getConsensusRule()),
                Boolean.TRUE.equals(config.getEarlyEndEnabled()),
                ResolutionRules.TieBreak.valueOf(config.getTieBreak()));
    }

    private Map<Integer, Integer> loadAffirmativeCounts(int eventId) {
        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT v.event_date_id, count(*) AS affirmative_count
                        FROM event_date_votes v
                        JOIN event_dates d ON d.id = v.event_date_id
                        JOIN event_vote_options o ON o.id = v.option_id
                        WHERE d.event_id = :eventId
                          AND o.position = :affirmativePosition
                        GROUP BY v.event_date_id
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("affirmativePosition", ResolutionRules.affirmativePosition()));

        Map<Integer, Integer> counts = new HashMap<>();
        while (rs.next()) {
            counts.put(rs.getInt("event_date_id"), rs.getInt("affirmative_count"));
        }
        return counts;
    }

    private int loadMemberCount(int groupId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM members WHERE group_id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                Integer.class);
        return count != null ? count : 0;
    }

    ValidatedRsvp validateRsvp(SaveRsvpDTO dto) {
        if (dto == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "An RSVP status is required");
        }
        String status = dto.getStatus() != null ? dto.getStatus().trim() : "";
        if (status.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "An RSVP status is required");
        }
        if (!RSVP_STATUSES.contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid RSVP status");
        }
        int guestCount = dto.getGuestCount() != null ? dto.getGuestCount() : 0;
        if (guestCount < 0 || guestCount > MAX_GUEST_COUNT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Guest count must be between 0 and " + MAX_GUEST_COUNT);
        }
        if ("NOT_GOING".equals(status)) {
            guestCount = 0;
        }
        return new ValidatedRsvp(status, guestCount);
    }

    private GetEventDTO mapRowToDTO(SqlRowSet rs) {
        GetEventDTO event = new GetEventDTO();
        event.setId(rs.getInt("id"));
        event.setTitle(rs.getString("title"));
        event.setDescription(rs.getString("description"));
        String status = rs.getString("status");
        event.setStatus(status);
        event.setLocation(rs.getString("location"));
        event.setAllDay(rs.getBoolean("all_day"));
        event.setStartTime(rs.getTime("start_time") != null
                ? rs.getTime("start_time").toLocalTime() : null);
        event.setEndTime(rs.getTime("end_time") != null
                ? rs.getTime("end_time").toLocalTime() : null);
        event.setTimeZone(rs.getString("time_zone"));
        event.setCreatedById(rs.getInt("created_by"));
        event.setCreatedByName(rs.getString("display_name"));
        event.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        Integer confirmedDateId = rs.getInt("confirmed_date_id");
        event.setConfirmedDateId(rs.wasNull() ? null : confirmedDateId);
        if (rs.getTimestamp("confirmed_at") != null) {
            event.setConfirmedAt(rs.getTimestamp("confirmed_at").toInstant());
        }
        event.setResolutionMethod(rs.getString("resolution_method"));
        Instant cancelledAt = rs.getTimestamp("cancelled_at") != null
                ? rs.getTimestamp("cancelled_at").toInstant() : null;
        event.setCancelledAt(cancelledAt);
        event.setCancelledBy(rs.getString("cancelled_by_name"));
        event.setArchived("CANCELLED".equals(status) && cancelledAt != null
                && cancelledAt.isBefore(Instant.now().minus(Duration.ofDays(archiveAfterDays))));
        Integer defaultDateId = rs.getInt("default_date_id");
        event.setDefaultDateId(rs.wasNull() ? null : defaultDateId);
        if (rs.getTimestamp("voting_cutoff") != null) {
            VotingConfigDTO votingConfig = new VotingConfigDTO();
            votingConfig.setVotingCutoff(rs.getTimestamp("voting_cutoff").toInstant());
            votingConfig.setResolutionMode(rs.getString("resolution_mode"));
            votingConfig.setMembersCanAddDates(rs.getBoolean("members_can_add_dates"));
            votingConfig.setConsensusRule(rs.getString("consensus_rule"));
            votingConfig.setEarlyEndEnabled(rs.getBoolean("early_end_enabled"));
            votingConfig.setTieBreak(rs.getString("tie_break"));
            event.setVotingConfig(votingConfig);
        }
        return event;
    }

    ValidatedEvent validate(SaveEventDTO dto) {
        if (dto == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Event details are required");
        }

        ValidatedEventDetails details = validateDetails(dto.getTitle(), dto.getDescription(),
                dto.getLocation(), dto.getAllDay(), dto.getStartTime(), dto.getEndTime());

        List<LocalDate> dates = validateDates(dto.getDates());
        LocalDate defaultDate = validateDefaultDate(dto.getDefaultDate(), dates);

        if (!details.allDay() && dates.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A start time requires at least one candidate date");
        }

        VotingConfigDTO votingConfig = dto.getVotingConfig();
        if (votingConfig != null && dates.size() < 2) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Voting requires at least two candidate dates");
        }
        if (votingConfig == null && dates.size() > 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "More than one candidate date requires voting settings");
        }

        ValidatedVotingConfig config = validateVotingConfig(votingConfig, null);

        return new ValidatedEvent(details.title(), details.description(), details.location(),
                details.allDay(), details.startTime(), details.endTime(),
                config.votingCutoff(), config.responseOptions(), config.resolutionMode(),
                config.membersCanAddDates(), config.consensusRule(), config.earlyEndEnabled(),
                config.tieBreak(), dates, defaultDate);
    }

    ValidatedEventDetails validateDetails(String requestedTitle, String requestedDescription,
                                          String requestedLocation, Boolean requestedAllDay,
                                          LocalTime requestedStartTime,
                                          LocalTime requestedEndTime) {
        String title = requestedTitle != null ? requestedTitle.trim() : "";
        if (title.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A title is required");
        }
        if (title.length() > MAX_TITLE_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The title must be " + MAX_TITLE_LENGTH + " characters or fewer");
        }

        String description = requestedDescription != null ? requestedDescription.trim() : "";
        if (description.isEmpty()) {
            description = null;
        }
        if (description != null && description.length() > MAX_DESCRIPTION_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The description must be " + MAX_DESCRIPTION_LENGTH + " characters or fewer");
        }

        String location = requestedLocation != null ? requestedLocation.trim() : "";
        if (location.isEmpty()) {
            location = null;
        }
        if (location != null && location.length() > MAX_LOCATION_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The location must be " + MAX_LOCATION_LENGTH + " characters or fewer");
        }

        boolean allDay = requestedAllDay == null || requestedAllDay;
        if (allDay) {
            if (requestedStartTime != null || requestedEndTime != null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "An all-day event cannot have a start or end time");
            }
        } else {
            if (requestedStartTime == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "A start time is required unless the event is all day");
            }
            if (requestedEndTime != null && !requestedEndTime.isAfter(requestedStartTime)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "The end time must be after the start time");
            }
        }

        return new ValidatedEventDetails(title, description, location, allDay,
                allDay ? null : requestedStartTime, allDay ? null : requestedEndTime);
    }

    ValidatedVotingConfig validateVotingConfig(VotingConfigDTO votingConfig,
                                                Instant unchangedCutoff) {
        if (votingConfig == null) {
            return new ValidatedVotingConfig(null, List.of(), "AUTOMATIC", true,
                    "MOST_VOTES", true, "EARLIEST");
        }
        Instant votingCutoff = votingConfig.getVotingCutoff();
        if (votingCutoff == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A voting cutoff is required");
        }
        boolean cutoffUnchanged = unchangedCutoff != null && unchangedCutoff.equals(votingCutoff);
        if (!cutoffUnchanged && !votingCutoff.isAfter(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The voting cutoff must be in the future");
        }
        List<String> responseOptions = validateResponseOptions(votingConfig.getResponseOptions());

        String requestedMode = votingConfig.getResolutionMode();
        String resolutionMode;
        if (requestedMode == null) {
            resolutionMode = "AUTOMATIC";
        } else if ("AUTOMATIC".equals(requestedMode) || "MANUAL".equals(requestedMode)) {
            resolutionMode = requestedMode;
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The resolution mode must be AUTOMATIC or MANUAL");
        }

        boolean membersCanAddDates = true;
        if (votingConfig.getMembersCanAddDates() != null) {
            membersCanAddDates = votingConfig.getMembersCanAddDates();
        }

        String requestedConsensusRule = votingConfig.getConsensusRule();
        String consensusRule;
        if (requestedConsensusRule == null) {
            consensusRule = "MOST_VOTES";
        } else if ("MOST_VOTES".equals(requestedConsensusRule)
                || "ALL_YES".equals(requestedConsensusRule)) {
            consensusRule = requestedConsensusRule;
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The consensus rule must be MOST_VOTES or ALL_YES");
        }

        boolean earlyEndEnabled = true;
        if (votingConfig.getEarlyEndEnabled() != null) {
            earlyEndEnabled = votingConfig.getEarlyEndEnabled();
        }

        String requestedTieBreak = votingConfig.getTieBreak();
        String tieBreak;
        if (requestedTieBreak == null) {
            tieBreak = "EARLIEST";
        } else if ("EARLIEST".equals(requestedTieBreak) || "LATEST".equals(requestedTieBreak)) {
            tieBreak = requestedTieBreak;
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The tie-break must be EARLIEST or LATEST");
        }

        return new ValidatedVotingConfig(votingCutoff, responseOptions, resolutionMode,
                membersCanAddDates, consensusRule, earlyEndEnabled, tieBreak);
    }

    private List<LocalDate> validateDates(List<LocalDate> requestedDates) {
        if (requestedDates == null || requestedDates.isEmpty()) {
            return List.of();
        }
        if (requestedDates.size() > MAX_CANDIDATE_DATES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "An event may have at most " + MAX_CANDIDATE_DATES + " candidate dates");
        }

        List<LocalDate> dates = new ArrayList<>();
        Set<LocalDate> seen = new HashSet<>();
        for (LocalDate date : requestedDates) {
            validateCandidateDate(date);
            if (!seen.add(date)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Candidate dates must be unique");
            }
            dates.add(date);
        }
        return dates;
    }

    private LocalDate validateCandidateDate(LocalDate date) {
        if (date == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A candidate date is required");
        }
        LocalDate today = LocalDate.now();
        if (date.isBefore(today)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Candidate dates must be today or later");
        }
        if (date.isAfter(today.plusDays(MAX_DATE_DAYS_AHEAD))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Candidate dates must be within " + MAX_DATE_DAYS_AHEAD + " days");
        }
        return date;
    }

    private LocalDate validateDefaultDate(LocalDate requestedDefaultDate, List<LocalDate> dates) {
        if (requestedDefaultDate != null) {
            if (!dates.contains(requestedDefaultDate)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "The default date must be one of the candidate dates");
            }
            return requestedDefaultDate;
        }
        return dates.stream().min(Comparator.naturalOrder()).orElse(null);
    }

    private List<String> validateResponseOptions(List<String> requestedOptions) {
        if (requestedOptions == null) {
            return List.of("Yes", "No");
        }
        if (requestedOptions.size() < MIN_VOTE_OPTIONS || requestedOptions.size() > MAX_VOTE_OPTIONS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Between " + MIN_VOTE_OPTIONS + " and " + MAX_VOTE_OPTIONS
                            + " response options are required");
        }

        List<String> options = new ArrayList<>();
        Set<String> seenLabels = new HashSet<>();
        for (String requested : requestedOptions) {
            String label = requested != null ? requested.trim() : "";
            if (label.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Response options cannot be blank");
            }
            if (label.length() > MAX_VOTE_OPTION_LENGTH) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Each response option must be " + MAX_VOTE_OPTION_LENGTH
                                + " characters or fewer");
            }
            if (!seenLabels.add(label.toLowerCase(Locale.ROOT))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Response options must be unique ignoring case");
            }
            options.add(label);
        }
        return options;
    }
}

package com.convoke.services;

import com.convoke.models.events.GetEventDTO;
import com.convoke.models.events.SaveEventDTO;
import com.convoke.models.history.GroupHistoryAction;
import com.convoke.models.members.ActingMember;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class EventService {

    public static final int MAX_TITLE_LENGTH = 200;
    public static final int MAX_DESCRIPTION_LENGTH = 2000;
    public static final int MAX_LOCATION_LENGTH = 200;

    private static final String SELECT_COLUMNS = """
            SELECT e.id, e.title, e.description, e.status,
                   e.location, e.all_day, e.start_time, e.end_time,
                   e.created_by, m.display_name, e.created_at
            FROM events e
            JOIN members m ON m.id = e.created_by
            """;

    private final NamedParameterJdbcTemplate namedParameterJdbcTemplate;
    private final GroupHistoryService groupHistoryService;

    private record ValidatedEvent(String title, String description, String location,
                                  boolean allDay, LocalTime startTime, LocalTime endTime) {
    }

    public EventService(NamedParameterJdbcTemplate namedParameterJdbcTemplate,
                        GroupHistoryService groupHistoryService) {
        this.namedParameterJdbcTemplate = namedParameterJdbcTemplate;
        this.groupHistoryService = groupHistoryService;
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
    @Transactional(readOnly = true)
    public List<GetEventDTO> list(int groupId) {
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
        return events;
    }

    /**
     * Returns one event scoped to the group. Another group's event id is reported as
     * 404 so it does not reveal that the event exists elsewhere.
     */
    @Transactional(readOnly = true)
    public GetEventDTO get(int groupId, int eventId) {
        return findById(groupId, eventId);
    }

    @Transactional(rollbackFor = Exception.class)
    public GetEventDTO create(int groupId, ActingMember actor, SaveEventDTO dto) {
        ValidatedEvent event = validate(dto);

        int eventId = insert(groupId, actor.memberId(), event);

        groupHistoryService.record(
                groupId, actor, GroupHistoryAction.EVENT_CREATED, event.title());

        return findById(groupId, eventId);
    }

    private int insert(int groupId, int createdById, ValidatedEvent event) {
        String sql = """
                INSERT INTO events (group_id, created_by, title, description,
                                    location, all_day, start_time, end_time)
                VALUES (:groupId, :createdById, :title, :description,
                        :location, :allDay, :startTime, :endTime)
                RETURNING id
                """;

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql,
                new MapSqlParameterSource()
                        .addValue("groupId", groupId)
                        .addValue("createdById", createdById)
                        .addValue("title", event.title())
                        .addValue("description", event.description())
                        .addValue("location", event.location())
                        .addValue("allDay", event.allDay())
                        .addValue("startTime", event.startTime())
                        .addValue("endTime", event.endTime()));

        if (!rs.next()) {
            throw new RuntimeException("Event insert returned no row");
        }
        return rs.getInt("id");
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
        return mapRowToDTO(rs);
    }

    private GetEventDTO mapRowToDTO(SqlRowSet rs) {
        GetEventDTO event = new GetEventDTO();
        event.setId(rs.getInt("id"));
        event.setTitle(rs.getString("title"));
        event.setDescription(rs.getString("description"));
        event.setStatus(rs.getString("status"));
        event.setLocation(rs.getString("location"));
        event.setAllDay(rs.getBoolean("all_day"));
        event.setStartTime(rs.getTime("start_time") != null
                ? rs.getTime("start_time").toLocalTime() : null);
        event.setEndTime(rs.getTime("end_time") != null
                ? rs.getTime("end_time").toLocalTime() : null);
        event.setCreatedById(rs.getInt("created_by"));
        event.setCreatedByName(rs.getString("display_name"));
        event.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        return event;
    }

    private ValidatedEvent validate(SaveEventDTO dto) {
        if (dto == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Event details are required");
        }

        String title = dto.getTitle() != null ? dto.getTitle().trim() : "";
        if (title.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A title is required");
        }
        if (title.length() > MAX_TITLE_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The title must be " + MAX_TITLE_LENGTH + " characters or fewer");
        }

        String description = dto.getDescription() != null ? dto.getDescription().trim() : "";
        if (description.isEmpty()) {
            description = null;
        }
        if (description != null && description.length() > MAX_DESCRIPTION_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The description must be " + MAX_DESCRIPTION_LENGTH + " characters or fewer");
        }

        String location = dto.getLocation() != null ? dto.getLocation().trim() : "";
        if (location.isEmpty()) {
            location = null;
        }
        if (location != null && location.length() > MAX_LOCATION_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The location must be " + MAX_LOCATION_LENGTH + " characters or fewer");
        }

        boolean allDay = dto.getAllDay() == null || dto.getAllDay();
        LocalTime startTime = dto.getStartTime();
        LocalTime endTime = dto.getEndTime();

        if (allDay) {
            if (startTime != null || endTime != null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "An all-day event cannot have a start or end time");
            }
        } else {
            if (startTime == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "A start time is required unless the event is all day");
            }
            if (endTime != null && !endTime.isAfter(startTime)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "The end time must be after the start time");
            }
        }

        return new ValidatedEvent(title, description, location, allDay, startTime, endTime);
    }
}

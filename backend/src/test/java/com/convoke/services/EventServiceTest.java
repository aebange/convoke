package com.convoke.services;

import com.convoke.models.events.AddEventDateDTO;
import com.convoke.models.events.CastVoteDTO;
import com.convoke.models.events.GetEventDTO;
import com.convoke.models.events.SaveEventDTO;
import com.convoke.models.events.SaveRsvpDTO;
import com.convoke.models.events.VotingConfigDTO;
import com.convoke.models.history.GroupHistoryAction;
import com.convoke.models.members.ActingMember;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EventServiceTest {

    @Mock
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @Mock
    private GroupHistoryService groupHistoryService;

    @Mock
    private EventResolutionService eventResolutionService;

    private EventService eventService() {
        return new EventService(namedParameterJdbcTemplate, groupHistoryService, eventResolutionService);
    }

    private SaveEventDTO validDto(List<LocalDate> dates) {
        SaveEventDTO dto = new SaveEventDTO();
        dto.setTitle("Games night");
        dto.setDates(dates);
        return dto;
    }

    private VotingConfigDTO votingConfig() {
        VotingConfigDTO config = new VotingConfigDTO();
        config.setVotingCutoff(Instant.now().plus(2, ChronoUnit.DAYS));
        return config;
    }

    private void assertBadRequest(SaveEventDTO dto) {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> eventService().validate(dto));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void rejectsMoreThanOneDateWithoutVotingConfig() {
        SaveEventDTO dto = validDto(List.of(
                LocalDate.now().plusDays(1), LocalDate.now().plusDays(2)));

        assertBadRequest(dto);
    }

    @Test
    void rejectsVotingConfigWithZeroDates() {
        SaveEventDTO dto = validDto(List.of());
        dto.setVotingConfig(votingConfig());

        assertBadRequest(dto);
    }

    @Test
    void rejectsVotingConfigWithOneDate() {
        SaveEventDTO dto = validDto(List.of(LocalDate.now().plusDays(1)));
        dto.setVotingConfig(votingConfig());

        assertBadRequest(dto);
    }

    @Test
    void rejectsPastDate() {
        SaveEventDTO dto = validDto(List.of(LocalDate.now().minusDays(1)));

        assertBadRequest(dto);
    }

    @Test
    void rejectsDuplicateDates() {
        LocalDate date = LocalDate.now().plusDays(3);
        SaveEventDTO dto = validDto(List.of(date, date));

        assertBadRequest(dto);
    }

    @Test
    void rejectsMoreThanTwentyDates() {
        List<LocalDate> dates = new ArrayList<>();
        for (int i = 1; i <= 21; i++) {
            dates.add(LocalDate.now().plusDays(i));
        }
        SaveEventDTO dto = validDto(dates);
        dto.setVotingConfig(votingConfig());

        assertBadRequest(dto);
    }

    @Test
    void rejectsDateMoreThan365DaysAhead() {
        SaveEventDTO dto = validDto(List.of(LocalDate.now().plusDays(366)));

        assertBadRequest(dto);
    }

    @Test
    void rejectsDefaultDateNotAmongCandidateDates() {
        SaveEventDTO dto = validDto(List.of(
                LocalDate.now().plusDays(1), LocalDate.now().plusDays(2)));
        dto.setDefaultDate(LocalDate.now().plusDays(3));
        dto.setVotingConfig(votingConfig());

        assertBadRequest(dto);
    }

    @Test
    void rejectsDefaultDateWithoutCandidateDates() {
        SaveEventDTO dto = validDto(List.of());
        dto.setDefaultDate(LocalDate.now().plusDays(1));

        assertBadRequest(dto);
    }

    @Test
    void rejectsStartTimeWithoutCandidateDate() {
        SaveEventDTO dto = validDto(List.of());
        dto.setAllDay(false);
        dto.setStartTime(java.time.LocalTime.of(19, 0));

        assertBadRequest(dto);
    }

    @Test
    void defaultsDefaultDateToEarliestCandidateDate() {
        SaveEventDTO dto = validDto(List.of(
                LocalDate.now().plusDays(5),
                LocalDate.now().plusDays(2),
                LocalDate.now().plusDays(8)));
        dto.setVotingConfig(votingConfig());
        EventService.ValidatedEvent validated = eventService().validate(dto);

        assertEquals(LocalDate.now().plusDays(2), validated.defaultDate());
    }

    @Test
    void usesExplicitDefaultDateWhenProvided() {
        LocalDate chosen = LocalDate.now().plusDays(5);
        SaveEventDTO dto = validDto(List.of(LocalDate.now().plusDays(2), chosen));
        dto.setDefaultDate(chosen);
        dto.setVotingConfig(votingConfig());

        EventService.ValidatedEvent validated = eventService().validate(dto);

        assertEquals(chosen, validated.defaultDate());
    }

    @Test
    void leavesDefaultDateNullWithoutCandidateDates() {
        EventService.ValidatedEvent validated =
                eventService().validate(validDto(List.of()));

        assertNull(validated.defaultDate());
    }

    private SaveRsvpDTO rsvpDto(String status, Integer guestCount) {
        SaveRsvpDTO dto = new SaveRsvpDTO();
        dto.setStatus(status);
        dto.setGuestCount(guestCount);
        return dto;
    }

    private void assertRsvpBadRequest(SaveRsvpDTO dto) {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> eventService().validateRsvp(dto));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void normalisesGuestCountToZeroForNotGoing() {
        EventService.ValidatedRsvp validated =
                eventService().validateRsvp(rsvpDto("NOT_GOING", 4));

        assertEquals("NOT_GOING", validated.status());
        assertEquals(0, validated.guestCount());
    }

    @Test
    void defaultsMissingGuestCountToZero() {
        EventService.ValidatedRsvp validated =
                eventService().validateRsvp(rsvpDto("GOING", null));

        assertEquals("GOING", validated.status());
        assertEquals(0, validated.guestCount());
    }

    @Test
    void keepsGuestCountForGoingAndMaybe() {
        assertEquals(2, eventService().validateRsvp(rsvpDto("GOING", 2)).guestCount());
        assertEquals(10, eventService().validateRsvp(rsvpDto("MAYBE", 10)).guestCount());
    }

    @Test
    void rejectsGuestCountOutsideRange() {
        assertRsvpBadRequest(rsvpDto("GOING", -1));
        assertRsvpBadRequest(rsvpDto("GOING", 11));
    }

    @Test
    void rejectsMissingOrInvalidRsvpStatus() {
        assertRsvpBadRequest(rsvpDto(null, 0));
        assertRsvpBadRequest(rsvpDto("   ", 0));
        assertRsvpBadRequest(rsvpDto("INVALID", 0));
        assertRsvpBadRequest(null);
    }

    @Test
    void setRsvpRejectsProposedEventWithoutWritingOrLogging() {
        SaveRsvpDTO dto = rsvpDto("GOING", 2);
        SqlRowSet eventRow = mock(SqlRowSet.class);
        when(eventRow.next()).thenReturn(true, false);
        when(eventRow.getString("title")).thenReturn("Games night");
        when(eventRow.getString("status")).thenReturn("PROPOSED");
        when(namedParameterJdbcTemplate.queryForRowSet(
                anyString(), any(SqlParameterSource.class))).thenReturn(eventRow);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> eventService().setRsvp(7, 42, new ActingMember(5, "Alice", "Europe/London"), dto));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("RSVPs open once the date is confirmed", ex.getReason());
        verify(namedParameterJdbcTemplate, never())
                .update(anyString(), any(SqlParameterSource.class));
        verifyNoInteractions(groupHistoryService);
    }

    @Test
    void setRsvpReturnsNotFoundWhenEventIsUnknown() {
        SaveRsvpDTO dto = rsvpDto("GOING", 2);
        SqlRowSet eventRow = mock(SqlRowSet.class);
        when(eventRow.next()).thenReturn(false);
        when(namedParameterJdbcTemplate.queryForRowSet(
                anyString(), any(SqlParameterSource.class))).thenReturn(eventRow);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> eventService().setRsvp(7, 99, new ActingMember(5, "Alice", "Europe/London"), dto));

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        assertEquals("Event not found", ex.getReason());
        verify(namedParameterJdbcTemplate, never())
                .update(anyString(), any(SqlParameterSource.class));
        verifyNoInteractions(groupHistoryService);
    }

    private SqlRowSet votingStateRow(String status, String title) {
        SqlRowSet row = mock(SqlRowSet.class);
        lenient().when(row.next()).thenReturn(true);
        lenient().when(row.getString("status")).thenReturn(status);
        lenient().when(row.getString("title")).thenReturn(title);
        return row;
    }

    @Test
    void cancelRejectsAlreadyCancelledEventWithoutWritingOrLogging() {
        SqlRowSet eventRow = votingStateRow("CANCELLED", "Games night");
        when(namedParameterJdbcTemplate.queryForRowSet(
                anyString(), any(SqlParameterSource.class))).thenReturn(eventRow);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> eventService().cancel(7, new ActingMember(5, "Alice", "Europe/London"), 42));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("Event is already cancelled", ex.getReason());
        verify(namedParameterJdbcTemplate, never())
                .update(anyString(), any(SqlParameterSource.class));
        verifyNoInteractions(groupHistoryService);
    }

    @Test
    void cancelUpdatesStatusAndRecordsHistory() {
        SqlRowSet lockRow = votingStateRow("PROPOSED", "Games night");

        SqlRowSet returnedRow = mock(SqlRowSet.class);
        lenient().when(returnedRow.next()).thenReturn(true, false);
        lenient().when(returnedRow.getString("title")).thenReturn("Games night");
        lenient().when(returnedRow.getString("status")).thenReturn("CANCELLED");
        lenient().when(returnedRow.getTimestamp("created_at"))
                .thenReturn(Timestamp.valueOf("2026-12-13 18:30:00"));

        SqlRowSet emptyDates = mock(SqlRowSet.class);
        when(emptyDates.next()).thenReturn(false);
        SqlRowSet emptyRsvps = mock(SqlRowSet.class);
        when(emptyRsvps.next()).thenReturn(false);

        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("SELECT e.id, e.status, e.title, e.voting_cutoff"),
                any(SqlParameterSource.class))).thenReturn(lockRow);
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("JOIN members cm"), any(SqlParameterSource.class)))
                .thenReturn(returnedRow);
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("FROM event_dates d"), any(SqlParameterSource.class)))
                .thenReturn(emptyDates);
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("FROM event_rsvps r"), any(SqlParameterSource.class)))
                .thenReturn(emptyRsvps);

        GetEventDTO cancelled = eventService().cancel(7, new ActingMember(5, "Alice", "Europe/London"), 42);

        assertEquals("CANCELLED", cancelled.getStatus());
        assertEquals("Games night", cancelled.getTitle());
        ArgumentCaptor<SqlParameterSource> params = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(namedParameterJdbcTemplate).update(
                contains("SET status = 'CANCELLED'"), params.capture());
        assertEquals(42, params.getValue().getValue("eventId"));
        assertEquals(7, params.getValue().getValue("groupId"));
        assertEquals(5, params.getValue().getValue("memberId"));
        verify(groupHistoryService).record(eq(7), any(ActingMember.class),
                eq(GroupHistoryAction.EVENT_CANCELLED), eq("Games night"));
    }

    @Test
    void castVoteRejectsCancelledEvent() {
        SqlRowSet eventRow = votingStateRow("CANCELLED", "Games night");
        when(namedParameterJdbcTemplate.queryForRowSet(
                anyString(), any(SqlParameterSource.class))).thenReturn(eventRow);
        CastVoteDTO dto = new CastVoteDTO();
        dto.setOptionId(3);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> eventService().castVote(7, 42, 11, new ActingMember(5, "Alice", "Europe/London"), dto));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("Event is cancelled", ex.getReason());
        verify(namedParameterJdbcTemplate, never())
                .update(anyString(), any(SqlParameterSource.class));
        verifyNoInteractions(groupHistoryService);
    }

    @Test
    void addDateRejectsCancelledEvent() {
        SqlRowSet eventRow = votingStateRow("CANCELLED", "Games night");
        when(namedParameterJdbcTemplate.queryForRowSet(
                anyString(), any(SqlParameterSource.class))).thenReturn(eventRow);
        AddEventDateDTO dto = new AddEventDateDTO();
        dto.setDate(LocalDate.now().plusDays(2));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> eventService().addDate(7, 42, new ActingMember(5, "Alice", "Europe/London"), dto));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("Event is cancelled", ex.getReason());
        verify(namedParameterJdbcTemplate, never())
                .update(anyString(), any(SqlParameterSource.class));
        verifyNoInteractions(groupHistoryService);
    }

    @Test
    void confirmDateRejectsCancelledEvent() {
        SqlRowSet eventRow = votingStateRow("CANCELLED", "Games night");
        when(namedParameterJdbcTemplate.queryForRowSet(
                anyString(), any(SqlParameterSource.class))).thenReturn(eventRow);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> eventService().confirmDate(7, 42, 11, new ActingMember(5, "Alice", "Europe/London")));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("Event is cancelled", ex.getReason());
        verify(namedParameterJdbcTemplate, never())
                .update(anyString(), any(SqlParameterSource.class));
        verifyNoInteractions(groupHistoryService);
    }

    @Test
    void setRsvpRejectsCancelledEvent() {
        SqlRowSet eventRow = votingStateRow("CANCELLED", "Games night");
        when(namedParameterJdbcTemplate.queryForRowSet(
                anyString(), any(SqlParameterSource.class))).thenReturn(eventRow);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> eventService().setRsvp(7, 42, new ActingMember(5, "Alice", "Europe/London"),
                        rsvpDto("GOING", 0)));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("Event is cancelled", ex.getReason());
        verify(namedParameterJdbcTemplate, never())
                .update(anyString(), any(SqlParameterSource.class));
        verifyNoInteractions(groupHistoryService);
    }

    private EventService.EventFields fields(String title, String description, String location,
                                            boolean allDay, LocalTime startTime,
                                            LocalTime endTime, Instant cutoff, String mode,
                                            boolean membersCanAddDates, List<String> options) {
        return fields(title, description, location, allDay, startTime, endTime, cutoff, mode,
                membersCanAddDates, options, "MOST_VOTES", true, "EARLIEST");
    }

    private EventService.EventFields fields(String title, String description, String location,
                                            boolean allDay, LocalTime startTime,
                                            LocalTime endTime, Instant cutoff, String mode,
                                            boolean membersCanAddDates, List<String> options,
                                            String consensusRule, boolean earlyEndEnabled,
                                            String tieBreak) {
        return new EventService.EventFields(title, description, location, allDay, startTime,
                endTime, cutoff, mode, membersCanAddDates, options,
                consensusRule, earlyEndEnabled, tieBreak);
    }

    @Test
    void describeChangesReturnsEmptyForNoOpEdit() {
        Instant cutoff = Instant.parse("2027-01-01T10:00:00Z");
        EventService.EventFields before = fields("Games night", "Bring snacks", "The Blue Door",
                false, LocalTime.of(19, 0), LocalTime.of(22, 0), cutoff, "AUTOMATIC", true,
                List.of("Yes", "No"));
        EventService.EventFields after = fields("Games night", "Bring snacks", "The Blue Door",
                false, LocalTime.of(19, 0), LocalTime.of(22, 0), cutoff, "AUTOMATIC", true,
                List.of("Yes", "No"));

        assertEquals("", EventService.describeChanges(before, after));
    }

    @Test
    void describeChangesListsTitleWithOldAndNewValuesAndOtherFieldNames() {
        Instant cutoff = Instant.parse("2027-01-01T10:00:00Z");
        EventService.EventFields before = fields("A", null, "Old place", true, null, null,
                cutoff, "AUTOMATIC", true, List.of("Yes", "No"));
        EventService.EventFields after = fields("B", "New description", "New place", true, null,
                null, cutoff.plusSeconds(3600), "MANUAL", false, List.of("Yes", "No"));

        assertEquals("title \"A\" -> \"B\"; description; location; voting cutoff; "
                        + "resolution mode; members can add dates",
                EventService.describeChanges(before, after));
    }

    @Test
    void describeChangesListsResponseOptionsWhenOrderChanges() {
        Instant cutoff = Instant.parse("2027-01-01T10:00:00Z");
        EventService.EventFields before = fields("Games night", null, null, true, null, null,
                cutoff, "AUTOMATIC", true, List.of("Yes", "No"));
        EventService.EventFields after = fields("Games night", null, null, true, null, null,
                cutoff, "AUTOMATIC", true, List.of("No", "Yes"));

        assertEquals("response options", EventService.describeChanges(before, after));
    }

    @Test
    void describeChangesListsResolutionSettingChanges() {
        Instant cutoff = Instant.parse("2027-01-01T10:00:00Z");
        EventService.EventFields before = fields("Games night", null, null, true, null, null,
                cutoff, "AUTOMATIC", true, List.of("Yes", "No"));
        EventService.EventFields after = fields("Games night", null, null, true, null, null,
                cutoff, "AUTOMATIC", true, List.of("Yes", "No"),
                "ALL_YES", false, "LATEST");

        assertEquals("consensus rule \"Most votes\" -> \"Everyone says yes\"; "
                        + "early end on -> off; tie-break \"Earliest date\" -> \"Latest date\"",
                EventService.describeChanges(before, after));
    }

    @Test
    void describeChangesListsTimeWhenShapeChanges() {
        EventService.EventFields before = fields("Games night", null, null, true, null, null,
                null, "AUTOMATIC", true, List.of());
        EventService.EventFields after = fields("Games night", null, null, false,
                LocalTime.of(19, 0), null, null, "AUTOMATIC", true, List.of());

        assertEquals("time", EventService.describeChanges(before, after));
    }

    @Test
    void validateVotingConfigAllowsUnchangedPastCutoff() {
        Instant past = Instant.now().minus(1, ChronoUnit.HOURS);
        VotingConfigDTO dto = new VotingConfigDTO();
        dto.setVotingCutoff(past);

        EventService.ValidatedVotingConfig validated =
                eventService().validateVotingConfig(dto, past);

        assertEquals(past, validated.votingCutoff());
    }

    @Test
    void validateVotingConfigRejectsChangedPastCutoff() {
        Instant past = Instant.now().minus(1, ChronoUnit.HOURS);
        VotingConfigDTO dto = new VotingConfigDTO();
        dto.setVotingCutoff(past.plusSeconds(60));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> eventService().validateVotingConfig(dto, past));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertEquals("The voting cutoff must be in the future", ex.getReason());
    }
}

package com.convoke.services;

import com.convoke.models.events.SaveEventDTO;
import com.convoke.models.events.VotingConfigDTO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
}

package com.convoke.controllers;

import com.convoke.config.AppConfig;
import com.convoke.config.SecurityConfig;
import com.convoke.models.events.AddEventDateDTO;
import com.convoke.models.events.CastVoteDTO;
import com.convoke.models.events.GetEventDTO;
import com.convoke.models.events.GetEventDateDTO;
import com.convoke.models.events.GetEventRsvpDTO;
import com.convoke.models.events.SaveEventDTO;
import com.convoke.models.events.SaveRsvpDTO;
import com.convoke.models.events.UpdateEventDTO;
import com.convoke.models.events.VotingConfigDTO;
import com.convoke.models.members.ActingMember;
import com.convoke.security.JwtService;
import com.convoke.security.LoginThrottle;
import com.convoke.services.ActingMemberService;
import com.convoke.services.AuthService;
import com.convoke.services.EventService;
import com.convoke.services.ExceptionService;
import com.convoke.services.GroupDetailsService;
import com.convoke.services.GroupSessionService;
import com.convoke.services.VoteResetRequiredException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = EventController.class)
@Import({SecurityConfig.class, AuthService.class, JwtService.class, AppConfig.class, LoginThrottle.class})
@TestPropertySource(properties = {
        "convoke.jwt.secret=" + EventControllerTest.SECRET,
        "convoke.jwt.expiration-days=30"
})
class EventControllerTest {

    static final String SECRET = "9xQ2fWmZ7vTbLk4nHs8dYc3aPe6uRj1iKg5oNq0wXzE=";
    static final String SESSION_VERSION = "66666666-6666-6666-6666-666666666666";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private GroupDetailsService groupDetailsService;

    @MockitoBean
    private GroupSessionService groupSessionService;

    @MockitoBean
    private EventService eventService;

    @MockitoBean
    private ExceptionService exceptionService;

    @MockitoBean
    private ActingMemberService actingMemberService;

    @BeforeEach
    void allowCurrentSessions() {
        lenient().when(groupSessionService.isCurrent(anyInt(), anyString())).thenReturn(true);
    }

    @Test
    void eventsRequireAuthentication() throws Exception {
        mockMvc.perform(get("/api/groups/MyGroup/events"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void listReturnsOkWithoutActingMemberHeader() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        when(eventService.list(7)).thenReturn(List.of(event(1, "Games night")));

        mockMvc.perform(get("/api/groups/MyGroup/events")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].title").value("Games night"))
                .andExpect(jsonPath("$[0].status").value("PROPOSED"))
                .andExpect(jsonPath("$[0].createdByName").value("Alice"));

        verify(eventService).assertGroupAccess("MyGroup", 7);
        verify(eventService).list(7);
    }

    @Test
    void getByIdReturnsOk() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        when(eventService.get(7, 1)).thenReturn(event(1, "Games night"));

        mockMvc.perform(get("/api/groups/MyGroup/events/1")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.description").value("Bring snacks"));

        verify(eventService).assertGroupAccess("MyGroup", 7);
        verify(eventService).get(7, 1);
    }

    @Test
    void getByIdReturnsNotFoundForUnknownEvent() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        when(eventService.get(7, 99))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found"));

        mockMvc.perform(get("/api/groups/MyGroup/events/99")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Event not found"));
    }

    @Test
    void writeWithoutActingMemberHeaderReturnsBadRequest() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);

        mockMvc.perform(post("/api/groups/MyGroup/events")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Acting member is required")));

        verifyNoInteractions(eventService);
    }

    @Test
    void createWithValidBodyReturnsCreated() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.create(eq(7), eq(actor), any(SaveEventDTO.class)))
                .thenReturn(event(42, "Games night"));

        mockMvc.perform(post("/api/groups/MyGroup/events")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night\",\"description\":\"Bring snacks\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.title").value("Games night"))
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.createdById").value(5))
                .andExpect(jsonPath("$.createdByName").value("Alice"));

        verify(eventService).assertGroupAccess("MyGroup", 7);
        verify(eventService).create(eq(7), eq(actor), any(SaveEventDTO.class));
    }

    @Test
    void createWithTimedEventReturnsCreated() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        GetEventDTO timed = event(42, "Games night");
        timed.setLocation("The Blue Door");
        timed.setAllDay(false);
        timed.setStartTime(LocalTime.of(19, 30));
        timed.setEndTime(LocalTime.of(22, 0));
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.create(eq(7), eq(actor), any(SaveEventDTO.class)))
                .thenReturn(timed);

        mockMvc.perform(post("/api/groups/MyGroup/events")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night\",\"location\":\"The Blue Door\","
                                + "\"allDay\":false,\"startTime\":\"19:30\",\"endTime\":\"22:00\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.location").value("The Blue Door"))
                .andExpect(jsonPath("$.allDay").value(false))
                .andExpect(jsonPath("$.startTime").value("19:30:00"))
                .andExpect(jsonPath("$.endTime").value("22:00:00"));

        verify(eventService).create(eq(7), eq(actor), any(SaveEventDTO.class));
    }

    @Test
    void createWithVotingConfigReturnsCreated() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        Instant cutoff = Instant.parse("2027-01-15T18:00:00Z");
        GetEventDTO withVoting = event(42, "Games night");
        VotingConfigDTO config = new VotingConfigDTO();
        config.setVotingCutoff(cutoff);
        config.setResponseOptions(List.of("Yes", "No"));
        config.setResolutionMode("AUTOMATIC");
        config.setMembersCanAddDates(true);
        withVoting.setVotingConfig(config);
        withVoting.setDefaultDateId(11);
        withVoting.setDates(List.of(date(10, LocalDate.of(2027, 1, 10)),
                date(11, LocalDate.of(2027, 1, 11))));
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.create(eq(7), eq(actor), any(SaveEventDTO.class)))
                .thenReturn(withVoting);

        mockMvc.perform(post("/api/groups/MyGroup/events")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night\","
                                + "\"dates\":[\"2027-01-10\",\"2027-01-11\"],"
                                + "\"votingConfig\":{"
                                + "\"votingCutoff\":\"2027-01-15T18:00:00Z\"}}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.votingConfig.votingCutoff").value("2027-01-15T18:00:00Z"))
                .andExpect(jsonPath("$.votingConfig.responseOptions", contains("Yes", "No")))
                .andExpect(jsonPath("$.votingConfig.resolutionMode").value("AUTOMATIC"))
                .andExpect(jsonPath("$.votingConfig.membersCanAddDates").value(true))
                .andExpect(jsonPath("$.defaultDateId").value(11))
                .andExpect(jsonPath("$.dates[0].id").value(10))
                .andExpect(jsonPath("$.dates[0].date").value("2027-01-10"))
                .andExpect(jsonPath("$.dates[0].addedByName").value("Alice"));

        verify(eventService).create(eq(7), eq(actor), argThat(dto ->
                dto.getVotingConfig() != null
                        && cutoff.equals(dto.getVotingConfig().getVotingCutoff())
                        && dto.getDates() != null && dto.getDates().size() == 2));
    }

    @Test
    void createWithInvalidVotingConfigReturnsBadRequest() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.create(eq(7), eq(actor), any(SaveEventDTO.class)))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "A voting cutoff is required"));

        mockMvc.perform(post("/api/groups/MyGroup/events")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night\",\"votingConfig\":{}}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("A voting cutoff is required"));

        verify(eventService).create(eq(7), eq(actor), any(SaveEventDTO.class));
    }

    @Test
    void createWithResolutionSettingsBindsThem() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        Instant cutoff = Instant.parse("2027-01-15T18:00:00Z");
        GetEventDTO withVoting = event(42, "Games night");
        VotingConfigDTO config = new VotingConfigDTO();
        config.setVotingCutoff(cutoff);
        config.setResponseOptions(List.of("Yes", "No"));
        config.setResolutionMode("AUTOMATIC");
        config.setMembersCanAddDates(true);
        config.setConsensusRule("ALL_YES");
        config.setEarlyEndEnabled(false);
        config.setTieBreak("LATEST");
        withVoting.setVotingConfig(config);
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.create(eq(7), eq(actor), any(SaveEventDTO.class)))
                .thenReturn(withVoting);

        mockMvc.perform(post("/api/groups/MyGroup/events")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night\","
                                + "\"dates\":[\"2027-01-10\",\"2027-01-11\"],"
                                + "\"votingConfig\":{"
                                + "\"votingCutoff\":\"2027-01-15T18:00:00Z\","
                                + "\"consensusRule\":\"ALL_YES\","
                                + "\"earlyEndEnabled\":false,"
                                + "\"tieBreak\":\"LATEST\"}}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.votingConfig.consensusRule").value("ALL_YES"))
                .andExpect(jsonPath("$.votingConfig.earlyEndEnabled").value(false))
                .andExpect(jsonPath("$.votingConfig.tieBreak").value("LATEST"));

        verify(eventService).create(eq(7), eq(actor), argThat(dto ->
                dto.getVotingConfig() != null
                        && "ALL_YES".equals(dto.getVotingConfig().getConsensusRule())
                        && Boolean.FALSE.equals(dto.getVotingConfig().getEarlyEndEnabled())
                        && "LATEST".equals(dto.getVotingConfig().getTieBreak())));
    }

    @Test
    void updateWithResolutionSettingsBindsThem() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        Instant cutoff = Instant.parse("2027-01-15T18:00:00Z");
        GetEventDTO updated = event(42, "Games night");
        VotingConfigDTO config = new VotingConfigDTO();
        config.setVotingCutoff(cutoff);
        config.setResponseOptions(List.of("Yes", "No"));
        config.setResolutionMode("AUTOMATIC");
        config.setMembersCanAddDates(true);
        config.setConsensusRule("ALL_YES");
        config.setEarlyEndEnabled(false);
        config.setTieBreak("LATEST");
        updated.setVotingConfig(config);
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.update(eq(7), eq(actor), eq(42), any(UpdateEventDTO.class)))
                .thenReturn(updated);

        mockMvc.perform(put("/api/groups/MyGroup/events/42")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night\",\"allDay\":true,"
                                + "\"votingConfig\":{"
                                + "\"votingCutoff\":\"2027-01-15T18:00:00Z\","
                                + "\"consensusRule\":\"ALL_YES\","
                                + "\"earlyEndEnabled\":false,"
                                + "\"tieBreak\":\"LATEST\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votingConfig.consensusRule").value("ALL_YES"))
                .andExpect(jsonPath("$.votingConfig.earlyEndEnabled").value(false))
                .andExpect(jsonPath("$.votingConfig.tieBreak").value("LATEST"));

        verify(eventService).update(eq(7), eq(actor), eq(42), argThat(dto ->
                dto.getVotingConfig() != null
                        && "ALL_YES".equals(dto.getVotingConfig().getConsensusRule())
                        && Boolean.FALSE.equals(dto.getVotingConfig().getEarlyEndEnabled())
                        && "LATEST".equals(dto.getVotingConfig().getTieBreak())));
    }

    @Test
    void invalidResolutionSettingsMapToBadRequest() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.create(eq(7), eq(actor), any(SaveEventDTO.class)))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "The consensus rule must be MOST_VOTES or ALL_YES"));
        when(eventService.update(eq(7), eq(actor), eq(42), any(UpdateEventDTO.class)))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "The tie-break must be EARLIEST or LATEST"));

        mockMvc.perform(post("/api/groups/MyGroup/events")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night\",\"votingConfig\":{"
                                + "\"votingCutoff\":\"2027-01-15T18:00:00Z\","
                                + "\"consensusRule\":\"MAJORITY\"}}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("The consensus rule must be MOST_VOTES or ALL_YES"));

        mockMvc.perform(put("/api/groups/MyGroup/events/42")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night\",\"allDay\":true,"
                                + "\"votingConfig\":{"
                                + "\"votingCutoff\":\"2027-01-15T18:00:00Z\","
                                + "\"tieBreak\":\"MIDDLE\"}}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("The tie-break must be EARLIEST or LATEST"));
    }

    @Test
    void createWithBlankTitleReturnsBadRequest() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.create(eq(7), eq(actor), any(SaveEventDTO.class)))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "A title is required"));

        mockMvc.perform(post("/api/groups/MyGroup/events")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("A title is required"));
    }

    @Test
    void getByIdSerializesDatesAndConfirmedDateId() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        GetEventDTO scheduled = event(42, "Games night");
        scheduled.setStatus("CONFIRMED");
        scheduled.setConfirmedDateId(11);
        scheduled.setDates(List.of(date(11, LocalDate.of(2027, 1, 11))));
        when(eventService.get(7, 42)).thenReturn(scheduled);

        mockMvc.perform(get("/api/groups/MyGroup/events/42")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(11))
                .andExpect(jsonPath("$.defaultDateId").value(nullValue()))
                .andExpect(jsonPath("$.dates[0].id").value(11))
                .andExpect(jsonPath("$.dates[0].date").value("2027-01-11"))
                .andExpect(jsonPath("$.dates[0].addedByName").value("Alice"))
                .andExpect(jsonPath("$.dates[0].votes").isEmpty());
    }


    @Test
    void updateReturnsOkAndUsesActingMember() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        GetEventDTO updated = event(42, "Games night 2");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.update(eq(7), eq(actor), eq(42), any(UpdateEventDTO.class)))
                .thenReturn(updated);

        mockMvc.perform(put("/api/groups/MyGroup/events/42")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night 2\",\"description\":\"Bring snacks\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.title").value("Games night 2"))
                .andExpect(jsonPath("$.description").value("Bring snacks"));

        verify(eventService).assertGroupAccess("MyGroup", 7);
        verify(eventService).update(eq(7), eq(actor), eq(42),
                argThat(dto -> "Games night 2".equals(dto.getTitle())
                        && "Bring snacks".equals(dto.getDescription())));
    }

    @Test
    void updateRequiresAuthentication() throws Exception {
        mockMvc.perform(put("/api/groups/MyGroup/events/42")
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night\"}"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(eventService);
    }

    @Test
    void updateWithoutActingMemberHeaderReturnsBadRequest() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);

        mockMvc.perform(put("/api/groups/MyGroup/events/42")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Acting member is required")));

        verifyNoInteractions(eventService);
    }

    @Test
    void updateMapsVoteResetConflictToJsonBody() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.update(eq(7), eq(actor), eq(42), any(UpdateEventDTO.class)))
                .thenThrow(new VoteResetRequiredException(3));

        mockMvc.perform(put("/api/groups/MyGroup/events/42")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night\"}"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("VOTE_RESET_REQUIRED"))
                .andExpect(jsonPath("$.voteCount").value(3));
    }

    @Test
    void addDateReturnsCreatedAndUsesActingMember() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        GetEventDTO updated = event(42, "Games night");
        updated.setDates(List.of(date(12, LocalDate.of(2027, 1, 12))));
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.addDate(eq(7), eq(42), eq(actor), any(AddEventDateDTO.class)))
                .thenReturn(updated);

        mockMvc.perform(post("/api/groups/MyGroup/events/42/dates")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2027-01-12\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.dates[0].date").value("2027-01-12"))
                .andExpect(jsonPath("$.dates[0].addedByName").value("Alice"));

        verify(eventService).assertGroupAccess("MyGroup", 7);
        verify(eventService).addDate(eq(7), eq(42), eq(actor),
                argThat(dto -> LocalDate.of(2027, 1, 12).equals(dto.getDate())));
    }

    @Test
    void addDateWithoutActingMemberHeaderReturnsBadRequest() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);

        mockMvc.perform(post("/api/groups/MyGroup/events/42/dates")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2027-01-12\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Acting member is required")));

        verifyNoInteractions(eventService);
    }

    @Test
    void addDateMapsForbiddenTo403() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.addDate(eq(7), eq(42), eq(actor), any(AddEventDateDTO.class)))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Members cannot add dates to this event"));

        mockMvc.perform(post("/api/groups/MyGroup/events/42/dates")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2027-01-12\"}"))
                .andExpect(status().isForbidden())
                .andExpect(content().string("Members cannot add dates to this event"));
    }

    @Test
    void castVoteReturnsOkAndUsesActingMember() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        GetEventDTO updated = event(42, "Games night");
        updated.setDates(List.of(date(11, LocalDate.of(2027, 1, 11))));
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.castVote(eq(7), eq(42), eq(11), eq(actor), any(CastVoteDTO.class)))
                .thenReturn(updated);

        mockMvc.perform(put("/api/groups/MyGroup/events/42/dates/11/vote")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"optionId\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dates[0].id").value(11));

        verify(eventService).assertGroupAccess("MyGroup", 7);
        verify(eventService).castVote(eq(7), eq(42), eq(11), eq(actor),
                argThat(dto -> Integer.valueOf(3).equals(dto.getOptionId())));
    }

    @Test
    void castVoteWithoutActingMemberHeaderReturnsBadRequest() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);

        mockMvc.perform(put("/api/groups/MyGroup/events/42/dates/11/vote")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"optionId\":3}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Acting member is required")));

        verifyNoInteractions(eventService);
    }

    @Test
    void castVoteMapsConflictTo409() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.castVote(eq(7), eq(42), eq(11), eq(actor), any(CastVoteDTO.class)))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT,
                        "Voting has closed for this event"));

        mockMvc.perform(put("/api/groups/MyGroup/events/42/dates/11/vote")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"optionId\":3}"))
                .andExpect(status().isConflict())
                .andExpect(content().string("Voting has closed for this event"));
    }

    @Test
    void castVoteMapsValidationErrorTo400() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.castVote(eq(7), eq(42), eq(11), eq(actor), any(CastVoteDTO.class)))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Invalid vote option"));

        mockMvc.perform(put("/api/groups/MyGroup/events/42/dates/11/vote")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"optionId\":99}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Invalid vote option"));
    }

    @Test
    void confirmDateReturnsOkAndUsesActingMember() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        GetEventDTO confirmed = event(42, "Games night");
        confirmed.setStatus("CONFIRMED");
        confirmed.setConfirmedDateId(11);
        confirmed.setResolutionMethod("MANUAL");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.confirmDate(7, 42, 11, actor)).thenReturn(confirmed);

        mockMvc.perform(post("/api/groups/MyGroup/events/42/confirm")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dateId\":11}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(11))
                .andExpect(jsonPath("$.resolutionMethod").value("MANUAL"));

        verify(eventService).assertGroupAccess("MyGroup", 7);
        verify(eventService).confirmDate(7, 42, 11, actor);
    }

    @Test
    void cancelReturnsOkAndUsesActingMember() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        GetEventDTO cancelled = event(42, "Games night");
        cancelled.setStatus("CANCELLED");
        cancelled.setCancelledAt(Instant.parse("2026-12-14T10:15:30Z"));
        cancelled.setCancelledBy("Alice");
        cancelled.setArchived(false);
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.cancel(7, actor, 42)).thenReturn(cancelled);

        mockMvc.perform(post("/api/groups/MyGroup/events/42/cancel")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelledAt").value("2026-12-14T10:15:30Z"))
                .andExpect(jsonPath("$.cancelledBy").value("Alice"))
                .andExpect(jsonPath("$.archived").value(false));

        verify(eventService).assertGroupAccess("MyGroup", 7);
        verify(eventService).cancel(7, actor, 42);
    }

    @Test
    void cancelRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/groups/MyGroup/events/42/cancel")
                        .header("X-Convoke-Member", "5"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(eventService);
    }

    @Test
    void cancelWithoutActingMemberHeaderReturnsBadRequest() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);

        mockMvc.perform(post("/api/groups/MyGroup/events/42/cancel")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Acting member is required")));

        verifyNoInteractions(eventService);
    }

    @Test
    void cancelMapsConflictTo409() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.cancel(7, actor, 42))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT,
                        "Event is already cancelled"));

        mockMvc.perform(post("/api/groups/MyGroup/events/42/cancel")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5"))
                .andExpect(status().isConflict())
                .andExpect(content().string("Event is already cancelled"));
    }

    @Test
    void confirmDateWithoutActingMemberHeaderReturnsBadRequest() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);

        mockMvc.perform(post("/api/groups/MyGroup/events/42/confirm")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dateId\":11}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Acting member is required")));

        verifyNoInteractions(eventService);
    }

    @Test
    void confirmDateMapsForbiddenAndConflict() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.confirmDate(7, 42, 11, actor))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Only the proposer can confirm a date"))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT,
                        "This event resolves automatically"));

        mockMvc.perform(post("/api/groups/MyGroup/events/42/confirm")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dateId\":11}"))
                .andExpect(status().isForbidden())
                .andExpect(content().string("Only the proposer can confirm a date"));

        mockMvc.perform(post("/api/groups/MyGroup/events/42/confirm")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dateId\":11}"))
                .andExpect(status().isConflict())
                .andExpect(content().string("This event resolves automatically"));
    }

    @Test
    void rsvpReturnsOkAndUsesActingMember() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        GetEventDTO updated = event(42, "Games night");
        updated.setStatus("CONFIRMED");
        GetEventRsvpDTO rsvp = new GetEventRsvpDTO();
        rsvp.setMemberId(5);
        rsvp.setMemberName("Alice");
        rsvp.setStatus("GOING");
        rsvp.setGuestCount(2);
        updated.setRsvps(List.of(rsvp));
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.setRsvp(eq(7), eq(42), eq(actor), any(SaveRsvpDTO.class)))
                .thenReturn(updated);

        mockMvc.perform(put("/api/groups/MyGroup/events/42/rsvp")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"GOING\",\"guestCount\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.rsvps[0].memberId").value(5))
                .andExpect(jsonPath("$.rsvps[0].memberName").value("Alice"))
                .andExpect(jsonPath("$.rsvps[0].status").value("GOING"))
                .andExpect(jsonPath("$.rsvps[0].guestCount").value(2));

        verify(eventService).assertGroupAccess("MyGroup", 7);
        verify(eventService).setRsvp(eq(7), eq(42), eq(actor), argThat(dto ->
                "GOING".equals(dto.getStatus())
                        && Integer.valueOf(2).equals(dto.getGuestCount())));
    }

    @Test
    void rsvpDefaultsGuestCountToZero() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        GetEventDTO updated = event(42, "Games night");
        updated.setStatus("CONFIRMED");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.setRsvp(eq(7), eq(42), eq(actor), any(SaveRsvpDTO.class)))
                .thenReturn(updated);

        mockMvc.perform(put("/api/groups/MyGroup/events/42/rsvp")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"MAYBE\"}"))
                .andExpect(status().isOk());

        verify(eventService).setRsvp(eq(7), eq(42), eq(actor), argThat(dto ->
                "MAYBE".equals(dto.getStatus())
                        && Integer.valueOf(0).equals(dto.getGuestCount())));
    }

    @Test
    void rsvpRequiresAuthentication() throws Exception {
        mockMvc.perform(put("/api/groups/MyGroup/events/42/rsvp")
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"GOING\"}"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(eventService);
    }

    @Test
    void rsvpWithoutActingMemberHeaderReturnsBadRequest() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);

        mockMvc.perform(put("/api/groups/MyGroup/events/42/rsvp")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"GOING\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Acting member is required")));

        verifyNoInteractions(eventService);
    }

    @Test
    void rsvpRejectsInvalidGuestCountAndMissingStatusBeforeService() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);

        mockMvc.perform(put("/api/groups/MyGroup/events/42/rsvp")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"GOING\",\"guestCount\":11}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Guest count must be between 0 and 10")));

        mockMvc.perform(put("/api/groups/MyGroup/events/42/rsvp")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"GOING\",\"guestCount\":-1}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(put("/api/groups/MyGroup/events/42/rsvp")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"guestCount\":2}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("An RSVP status is required")));

        verifyNoInteractions(eventService, actingMemberService);
    }

    @Test
    void rsvpMapsConflictTo409() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.setRsvp(eq(7), eq(42), eq(actor), any(SaveRsvpDTO.class)))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT,
                        "RSVPs open once the date is confirmed"));

        mockMvc.perform(put("/api/groups/MyGroup/events/42/rsvp")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"GOING\"}"))
                .andExpect(status().isConflict())
                .andExpect(content().string("RSVPs open once the date is confirmed"));
    }

    @Test
    void rsvpMapsInvalidStatusErrorTo400() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);
        when(eventService.setRsvp(eq(7), eq(42), eq(actor), any(SaveRsvpDTO.class)))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Invalid RSVP status"));

        mockMvc.perform(put("/api/groups/MyGroup/events/42/rsvp")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"INVALID\",\"guestCount\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Invalid RSVP status"));
    }

    private GetEventDateDTO date(int id, LocalDate date) {
        GetEventDateDTO dto = new GetEventDateDTO();
        dto.setId(id);
        dto.setDate(date);
        dto.setAddedByName("Alice");
        dto.setVotes(List.of());
        return dto;
    }

    private GetEventDTO event(int id, String title) {
        GetEventDTO dto = new GetEventDTO();
        dto.setId(id);
        dto.setTitle(title);
        dto.setDescription("Bring snacks");
        dto.setStatus("PROPOSED");
        dto.setAllDay(true);
        dto.setCreatedById(5);
        dto.setCreatedByName("Alice");
        dto.setCreatedAt(LocalDateTime.of(2026, 12, 13, 18, 30));
        return dto;
    }
}

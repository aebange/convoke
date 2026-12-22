package com.convoke.controllers;

import com.convoke.config.AppConfig;
import com.convoke.config.SecurityConfig;
import com.convoke.models.availability.AvailabilityDayStatus;
import com.convoke.models.availability.AvailabilityKind;
import com.convoke.models.availability.AvailabilityStatus;
import com.convoke.models.availability.GetAvailabilityDTO;
import com.convoke.models.availability.GetAvailabilitySummaryDTO;
import com.convoke.models.availability.SaveAvailabilityDTO;
import com.convoke.models.members.ActingMember;
import com.convoke.security.JwtService;
import com.convoke.security.LoginThrottle;
import com.convoke.services.ActingMemberService;
import com.convoke.services.AuthService;
import com.convoke.services.AvailabilityService;
import com.convoke.services.ExceptionService;
import com.convoke.services.GroupDetailsService;
import com.convoke.services.GroupSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AvailabilityController.class)
@Import({SecurityConfig.class, AuthService.class, JwtService.class, AppConfig.class, LoginThrottle.class})
@TestPropertySource(properties = {
        "convoke.jwt.secret=" + AvailabilityControllerTest.SECRET,
        "convoke.jwt.expiration-days=30"
})
class AvailabilityControllerTest {

    static final String SECRET = "3rs1PJDRvUbfiE69leG8gCWeTF1UL9BM/CRfKCIblfE=";
    static final String SESSION_VERSION = "55555555-5555-5555-5555-555555555555";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private GroupDetailsService groupDetailsService;

    @MockitoBean
    private GroupSessionService groupSessionService;

    @MockitoBean
    private AvailabilityService availabilityService;

    @MockitoBean
    private ExceptionService exceptionService;

    @MockitoBean
    private ActingMemberService actingMemberService;

    @BeforeEach
    void allowCurrentSessions() {
        lenient().when(groupSessionService.isCurrent(anyInt(), anyString())).thenReturn(true);
    }

    @Test
    void availabilityRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/groups/MyGroup/availability"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void getNeedsNoActingMemberHeader() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        when(availabilityService.list(eq(7), any(LocalDate.class), any(LocalDate.class), isNull()))
                .thenReturn(List.of());

        mockMvc.perform(get("/api/groups/MyGroup/availability")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());

        verify(availabilityService).assertGroupAccess("MyGroup", 7);

        ArgumentCaptor<LocalDate> fromCaptor = ArgumentCaptor.forClass(LocalDate.class);
        ArgumentCaptor<LocalDate> toCaptor = ArgumentCaptor.forClass(LocalDate.class);
        verify(availabilityService).list(eq(7), fromCaptor.capture(), toCaptor.capture(), isNull());
        assertThat(fromCaptor.getValue()).isEqualTo(LocalDate.now());
        assertThat(toCaptor.getValue()).isEqualTo(fromCaptor.getValue().plusDays(90));
    }

    @Test
    void rejectsMalformedDateParameterWithBadRequest() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);

        mockMvc.perform(get("/api/groups/MyGroup/availability")
                        .param("from", "not-a-date")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsToDateBeforeFromDate() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);

        mockMvc.perform(get("/api/groups/MyGroup/availability")
                        .param("from", "2027-01-01")
                        .param("to", "2026-01-01")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());
    }

    @Test
    void writeWithoutActingMemberHeaderReturnsBadRequest() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);

        mockMvc.perform(post("/api/groups/MyGroup/members/5/availability")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"DAY\",\"date\":\"2026-12-24\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Acting member is required")));

        verifyNoInteractions(availabilityService);
    }

    @Test
    void writeWithActingMemberReturnsCreated() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);

        GetAvailabilityDTO created = new GetAvailabilityDTO();
        created.setId(99);
        created.setMemberId(5);
        created.setDisplayName("Alice");
        created.setKind(AvailabilityKind.DAY);
        created.setStatus(AvailabilityStatus.FREE);
        created.setDate(LocalDate.of(2026, 12, 24));
        when(availabilityService.create(eq(7), eq(5), any(SaveAvailabilityDTO.class), eq(actor)))
                .thenReturn(created);

        mockMvc.perform(post("/api/groups/MyGroup/members/5/availability")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"DAY\",\"date\":\"2026-12-24\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(99))
                .andExpect(jsonPath("$.kind").value("DAY"))
                .andExpect(jsonPath("$.status").value("FREE"));

        verify(availabilityService).create(eq(7), eq(5), any(SaveAvailabilityDTO.class), eq(actor));
    }

    @Test
    void updateReturnsOkAndDeleteReturnsNoContent() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        ActingMember actor = new ActingMember(5, "Alice", "Europe/London");
        when(actingMemberService.resolve(7, 5)).thenReturn(actor);

        GetAvailabilityDTO updated = new GetAvailabilityDTO();
        updated.setId(99);
        updated.setMemberId(5);
        updated.setDisplayName("Alice");
        updated.setKind(AvailabilityKind.DAY);
        updated.setStatus(AvailabilityStatus.BUSY);
        updated.setDate(LocalDate.of(2026, 12, 24));
        when(availabilityService.update(eq(7), eq(5), eq(99), any(SaveAvailabilityDTO.class), eq(actor)))
                .thenReturn(updated);

        mockMvc.perform(put("/api/groups/MyGroup/members/5/availability/99")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"DAY\",\"status\":\"BUSY\",\"date\":\"2026-12-24\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("BUSY"));

        mockMvc.perform(delete("/api/groups/MyGroup/members/5/availability/99")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", "5"))
                .andExpect(status().isNoContent());

        verify(availabilityService).delete(7, 5, 99, actor);
    }

    @Test
    void rejectsDateRangeLongerThan366Days() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);

        mockMvc.perform(get("/api/groups/MyGroup/availability")
                        .param("from", "2026-01-01")
                        .param("to", "2027-01-10")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());
    }

    @Test
    void summaryRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/groups/MyGroup/availability/summary"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void summaryReturnsResolvedGridWithoutActingMemberHeader() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        LocalDate from = LocalDate.of(2026, 3, 2);
        LocalDate to = LocalDate.of(2026, 3, 8);

        GetAvailabilitySummaryDTO summary = new GetAvailabilitySummaryDTO();
        summary.setFrom(from);
        summary.setTo(to);

        GetAvailabilitySummaryDTO.WindowSummary window = new GetAvailabilitySummaryDTO.WindowSummary();
        window.setStartTime(java.time.LocalTime.of(9, 0));
        window.setEndTime(java.time.LocalTime.of(12, 0));
        window.setStatus(AvailabilityStatus.BUSY);

        GetAvailabilitySummaryDTO.DaySummary day = new GetAvailabilitySummaryDTO.DaySummary();
        day.setDate(from);
        day.setStatus(AvailabilityDayStatus.PARTIAL);
        day.setWindows(List.of(window));

        GetAvailabilitySummaryDTO.MemberSummary member = new GetAvailabilitySummaryDTO.MemberSummary();
        member.setMemberId(5);
        member.setDisplayName("Alice");
        member.setDays(List.of(day));

        summary.setMembers(List.of(member));
        when(availabilityService.summary("MyGroup", 7, from, to, null)).thenReturn(summary);

        mockMvc.perform(get("/api/groups/MyGroup/availability/summary")
                        .param("from", from.toString())
                        .param("to", to.toString())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2026-03-02"))
                .andExpect(jsonPath("$.to").value("2026-03-08"))
                .andExpect(jsonPath("$.members[0].displayName").value("Alice"))
                .andExpect(jsonPath("$.members[0].days[0].status").value("PARTIAL"))
                .andExpect(jsonPath("$.members[0].days[0].windows[0].startTime").value("09:00:00"))
                .andExpect(jsonPath("$.members[0].days[0].windows[0].endTime").value("12:00:00"))
                .andExpect(jsonPath("$.members[0].days[0].windows[0].status").value("BUSY"));

        verify(availabilityService).summary("MyGroup", 7, from, to, null);
    }

    @Test
    void summaryAppliesDefaultRangeWhenDatesAreOmitted() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        when(availabilityService.summary(eq("MyGroup"), eq(7), any(LocalDate.class), any(LocalDate.class), isNull()))
                .thenReturn(new GetAvailabilitySummaryDTO());

        mockMvc.perform(get("/api/groups/MyGroup/availability/summary")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        ArgumentCaptor<LocalDate> fromCaptor = ArgumentCaptor.forClass(LocalDate.class);
        ArgumentCaptor<LocalDate> toCaptor = ArgumentCaptor.forClass(LocalDate.class);
        verify(availabilityService).summary(eq("MyGroup"), eq(7), fromCaptor.capture(), toCaptor.capture(), isNull());
        assertThat(fromCaptor.getValue()).isEqualTo(LocalDate.now());
        assertThat(toCaptor.getValue()).isEqualTo(fromCaptor.getValue().plusDays(90));
    }

    @Test
    void summaryRejectsToDateBeforeFromDate() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);

        mockMvc.perform(get("/api/groups/MyGroup/availability/summary")
                        .param("from", "2027-01-01")
                        .param("to", "2026-01-01")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(availabilityService);
    }

    @Test
    void summaryRejectsRangeLongerThan366Days() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);

        mockMvc.perform(get("/api/groups/MyGroup/availability/summary")
                        .param("from", "2026-01-01")
                        .param("to", "2027-01-10")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(availabilityService);
    }

    @Test
    void listPassesValidatedViewerTimeZoneToService() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        when(availabilityService.list(eq(7), any(LocalDate.class), any(LocalDate.class), eq("Asia/Tokyo")))
                .thenReturn(List.of());

        mockMvc.perform(get("/api/groups/MyGroup/availability")
                        .param("viewerTimeZone", "Asia/Tokyo")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());

        verify(availabilityService).list(eq(7), any(LocalDate.class), any(LocalDate.class), eq("Asia/Tokyo"));
    }

    @Test
    void listRejectsInvalidViewerTimeZoneWithBadRequest() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);

        mockMvc.perform(get("/api/groups/MyGroup/availability")
                        .param("viewerTimeZone", "Not/AZone")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Invalid timezone"));

        verifyNoInteractions(availabilityService);
    }

    @Test
    void summaryPassesValidatedViewerTimeZoneToService() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        LocalDate from = LocalDate.of(2026, 3, 2);
        LocalDate to = LocalDate.of(2026, 3, 8);
        when(availabilityService.summary("MyGroup", 7, from, to, "Europe/London"))
                .thenReturn(new GetAvailabilitySummaryDTO());

        mockMvc.perform(get("/api/groups/MyGroup/availability/summary")
                        .param("from", from.toString())
                        .param("to", to.toString())
                        .param("viewerTimeZone", "Europe/London")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        verify(availabilityService).summary("MyGroup", 7, from, to, "Europe/London");
    }

    @Test
    void summaryRejectsInvalidViewerTimeZoneWithBadRequest() throws Exception {
        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);

        mockMvc.perform(get("/api/groups/MyGroup/availability/summary")
                        .param("viewerTimeZone", "Not/AZone")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Invalid timezone"));

        verifyNoInteractions(availabilityService);
    }
}
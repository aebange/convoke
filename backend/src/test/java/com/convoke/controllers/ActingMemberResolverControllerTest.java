package com.convoke.controllers;

import com.convoke.config.AppConfig;
import com.convoke.config.SecurityConfig;
import com.convoke.models.members.ActingMember;
import com.convoke.security.JwtService;
import com.convoke.security.LoginThrottle;
import com.convoke.services.ActingMemberService;
import com.convoke.services.AuthService;
import com.convoke.services.ExceptionService;
import com.convoke.services.GroupDetailsService;
import com.convoke.services.GroupHistoryService;
import com.convoke.services.GroupSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ActingMemberTestController.class)
@Import({SecurityConfig.class, AuthService.class, JwtService.class, AppConfig.class, LoginThrottle.class})
@TestPropertySource(properties = {
        "convoke.jwt.secret=" + ActingMemberResolverControllerTest.SECRET,
        "convoke.jwt.expiration-days=30"
})
class ActingMemberResolverControllerTest {

    static final String SECRET = "3rs1PJDRvUbfiE69leG8gCWeTF1UL9BM/CRfKCIblfE=";
    static final String SESSION_VERSION = "44444444-4444-4444-4444-444444444444";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private GroupDetailsService groupDetailsService;

    @MockitoBean
    private GroupSessionService groupSessionService;

    @MockitoBean
    private ActingMemberService actingMemberService;

    @MockitoBean
    private GroupHistoryService groupHistoryService;

    @MockitoBean
    private ExceptionService exceptionService;

    @BeforeEach
    void allowCurrentSessions() {
        lenient().when(groupSessionService.isCurrent(anyInt(), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(true);
    }

    @Test
    void resolvesTheActingMemberFromTheHeader() throws Exception {
        when(actingMemberService.resolve(7, 101)).thenReturn(new ActingMember(101, "Alice", "Europe/London"));

        mockMvc.perform(post("/api/test/acting-member")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION))
                        .header("X-Convoke-Member", "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.memberId").value(101))
                .andExpect(jsonPath("$.displayName").value("Alice"));

        verify(actingMemberService).resolve(7, 101);
    }

    @Test
    void missingHeaderIsRejectedAsRequired() throws Exception {
        mockMvc.perform(post("/api/test/acting-member")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION)))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Acting member is required"));

        verify(actingMemberService, never()).resolve(anyInt(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void nonNumericHeaderIsRejected() throws Exception {
        mockMvc.perform(post("/api/test/acting-member")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION))
                        .header("X-Convoke-Member", "not-a-number"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Invalid acting member"));

        verify(actingMemberService, never()).resolve(anyInt(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void invalidMemberFromTheServiceIsRejected() throws Exception {
        when(actingMemberService.resolve(7, 999))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid acting member"));

        mockMvc.perform(post("/api/test/acting-member")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION))
                        .header("X-Convoke-Member", "999"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Invalid acting member"));
    }

    @Test
    void requestWithoutJwtIsUnauthorizedBeforeResolution() throws Exception {
        mockMvc.perform(post("/api/test/acting-member")
                        .header("X-Convoke-Member", "101"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(actingMemberService);
    }

    @Test
    void validatesAgainstTheGroupInTheJwt() throws Exception {
        when(actingMemberService.resolve(8, 101)).thenReturn(new ActingMember(101, "Alice", "Europe/London"));

        mockMvc.perform(post("/api/test/acting-member")
                        .header("Authorization", "Bearer " + jwtService.issue(8, "OtherGroup", SESSION_VERSION))
                        .header("X-Convoke-Member", "101"))
                .andExpect(status().isOk());

        verify(actingMemberService).resolve(8, 101);
        verify(actingMemberService, never()).resolve(7, 101);
    }
}

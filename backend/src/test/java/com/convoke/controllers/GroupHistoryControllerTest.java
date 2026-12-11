package com.convoke.controllers;

import com.convoke.config.AppConfig;
import com.convoke.config.SecurityConfig;
import com.convoke.models.history.GroupHistoryEntryDTO;
import com.convoke.security.JwtService;
import com.convoke.security.LoginThrottle;
import com.convoke.services.ActingMemberService;
import com.convoke.services.AuthService;
import com.convoke.services.ExceptionService;
import com.convoke.services.GroupDetailsService;
import com.convoke.services.GroupHistoryService;
import com.convoke.services.GroupSessionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = GroupHistoryController.class)
@Import({SecurityConfig.class, AuthService.class, JwtService.class, AppConfig.class, LoginThrottle.class})
@TestPropertySource(properties = {
        "convoke.jwt.secret=" + GroupHistoryControllerTest.SECRET,
        "convoke.jwt.expiration-days=30"
})
class GroupHistoryControllerTest {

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
    private GroupHistoryService groupHistoryService;

    @MockitoBean
    private ExceptionService exceptionService;

    @MockitoBean
    private ActingMemberService actingMemberService;

    @org.junit.jupiter.api.BeforeEach
    void allowCurrentSessions() {
        org.mockito.Mockito.lenient()
                .when(groupSessionService.isCurrent(org.mockito.ArgumentMatchers.anyInt(),
                        org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(true);
    }

    @Test
    void returnsTheAuthenticatedGroupsHistory() throws Exception {
        GroupHistoryEntryDTO entry = new GroupHistoryEntryDTO();
        entry.setId(42);
        entry.setActorName("Alice");
        entry.setAction("MEMBER_ADDED");
        entry.setDetails("Added Alice");
        entry.setCreatedAt(LocalDateTime.of(2026, 1, 2, 3, 4, 5));

        String token = jwtService.issue(7, "MyGroup", SESSION_VERSION);
        when(groupHistoryService.getHistory("MyGroup", 7)).thenReturn(List.of(entry));

        MvcResult result = mockMvc.perform(get("/api/groups/MyGroup/history")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(42))
                .andExpect(jsonPath("$[0].actorName").value("Alice"))
                .andExpect(jsonPath("$[0].action").value("MEMBER_ADDED"))
                .andExpect(jsonPath("$[0].details").value("Added Alice"))
                .andExpect(jsonPath("$[0].createdAt").isNotEmpty())
                .andExpect(jsonPath("$[0].passwordHash").doesNotExist())
                .andExpect(jsonPath("$[0].adminPassphraseHash").doesNotExist())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body)
                .doesNotContain(token)
                .doesNotContain("passwordHash")
                .doesNotContain("adminPassphraseHash");

        verify(groupHistoryService).getHistory("MyGroup", 7);
    }

    @Test
    void returnsGenericNotFoundForAnotherGroupsHistory() throws Exception {
        when(groupHistoryService.getHistory("OtherGroup", 7))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found"));

        mockMvc.perform(get("/api/groups/OtherGroup/history")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION)))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"))
                .andExpect(content().string(not(containsString("OtherGroup"))));

        verify(groupHistoryService).getHistory("OtherGroup", 7);
    }

    @Test
    void historyRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/groups/MyGroup/history"))
                .andExpect(status().isUnauthorized());
    }
}

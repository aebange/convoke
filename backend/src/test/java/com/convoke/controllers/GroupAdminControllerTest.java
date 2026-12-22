package com.convoke.controllers;

import com.convoke.config.AppConfig;
import com.convoke.config.SecurityConfig;
import com.convoke.models.groups.AdminActionDTO;
import com.convoke.models.groups.AdminCreateMemberDTO;
import com.convoke.models.groups.ChangeAdminPassphraseDTO;
import com.convoke.models.groups.ChangeGroupPasswordDTO;
import com.convoke.models.groups.RenameGroupDTO;
import com.convoke.models.members.GetMemberDTO;
import com.convoke.security.JwtService;
import com.convoke.services.ActingMemberService;
import com.convoke.services.ExceptionService;
import com.convoke.services.GroupDetailsService;
import com.convoke.services.GroupService;
import com.convoke.services.GroupSessionService;
import com.convoke.services.GroupSession;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = GroupController.class)
@Import({SecurityConfig.class, JwtService.class, AppConfig.class})
@TestPropertySource(properties = {
        "convoke.jwt.secret=" + GroupAdminControllerTest.SECRET,
        "convoke.jwt.expiration-days=30"
})
class GroupAdminControllerTest {

    static final String SECRET = "3rs1PJDRvUbfiE69leG8gCWeTF1UL9BM/CRfKCIblfE=";
    static final String SESSION_VERSION = "44444444-4444-4444-4444-444444444444";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private GroupDetailsService groupDetailsService;

    @MockitoBean
    private GroupService groupService;

    @MockitoBean
    private GroupSessionService groupSessionService;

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
    void verifyAdminUsesTokenGroupAndRequestBody() throws Exception {
        mockMvc.perform(post("/api/groups/MyGroup/admin/verify")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adminPassphrase\":\"admin456\",\"actorMemberId\":101}"))
                .andExpect(status().isNoContent());

        verify(groupService).verifyAdmin(
                eq("MyGroup"),
                eq(7),
                argThat(dto -> "admin456".equals(dto.getAdminPassphrase())
                        && Integer.valueOf(101).equals(dto.getActorMemberId())));
    }

    @Test
    void verifyAdminRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/groups/MyGroup/admin/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adminPassphrase\":\"admin456\",\"actorMemberId\":101}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void verifyAdminPropagatesGenericForbiddenWithoutSecrets() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Incorrect admin passphrase"))
                .when(groupService).verifyAdmin(eq("MyGroup"), eq(7), org.mockito.ArgumentMatchers.any(AdminActionDTO.class));

        MvcResult result = mockMvc.perform(post("/api/groups/MyGroup/admin/verify")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adminPassphrase\":\"admin456\",\"actorMemberId\":101}"))
                .andExpect(status().isForbidden())
                .andReturn();

        assertThat(result.getResponse().getContentAsString())
                .isEqualTo("Incorrect admin passphrase")
                .doesNotContain("admin456")
                .doesNotContain("Hash");
    }

    @Test
    void renameGroupReturnsFreshSessionForNewName() throws Exception {
        GroupSession renamed = new GroupSession(7, "RenamedGroup", SESSION_VERSION + "-new");
        when(groupService.renameGroup(eq("MyGroup"), eq(7), any(RenameGroupDTO.class)))
                .thenReturn(renamed);

        MvcResult result = mockMvc.perform(put("/api/groups/MyGroup/admin/name")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adminPassphrase\":\"admin456\",\"actorMemberId\":101,"
                                + "\"newName\":\"RenamedGroup\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.groupId").value(7))
                .andExpect(jsonPath("$.groupName").value("RenamedGroup"))
                .andReturn();

        String returnedToken = objectMapper.readTree(result.getResponse().getContentAsString())
                .get("token").asText();
        assertEquals(SESSION_VERSION + "-new", jwtService.parse(returnedToken).get("sv", String.class));

        verify(groupService).renameGroup(
                eq("MyGroup"),
                eq(7),
                argThat(dto -> "admin456".equals(dto.getAdminPassphrase())
                        && Integer.valueOf(101).equals(dto.getActorMemberId())
                        && "RenamedGroup".equals(dto.getNewName())));
    }

    @Test
    void changeGroupPasswordUsesTokenGroupAndReturnsFreshSession() throws Exception {
        when(groupService.changeGroupPassword(eq("MyGroup"), eq(7), any(ChangeGroupPasswordDTO.class)))
                .thenReturn(new GroupSession(7, "MyGroup", SESSION_VERSION + "-password"));

        MvcResult result = mockMvc.perform(put("/api/groups/MyGroup/admin/password")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adminPassphrase\":\"admin456\",\"actorMemberId\":101,"
                                + "\"newPassword\":\"newpass123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.groupId").value(7))
                .andExpect(jsonPath("$.groupName").value("MyGroup"))
                .andReturn();

        String returnedToken = objectMapper.readTree(result.getResponse().getContentAsString())
                .get("token").asText();
        assertEquals(SESSION_VERSION + "-password", jwtService.parse(returnedToken).get("sv", String.class));

        verify(groupService).changeGroupPassword(
                eq("MyGroup"),
                eq(7),
                argThat(dto -> "admin456".equals(dto.getAdminPassphrase())
                        && Integer.valueOf(101).equals(dto.getActorMemberId())
                        && "newpass123".equals(dto.getNewPassword())));
    }

    @Test
    void changeAdminPassphraseUsesTokenGroupAndReturnsFreshSession() throws Exception {
        when(groupService.changeAdminPassphrase(eq("MyGroup"), eq(7), any(ChangeAdminPassphraseDTO.class)))
                .thenReturn(new GroupSession(7, "MyGroup", SESSION_VERSION + "-passphrase"));

        MvcResult result = mockMvc.perform(put("/api/groups/MyGroup/admin/passphrase")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adminPassphrase\":\"admin456\",\"actorMemberId\":101,"
                                + "\"newAdminPassphrase\":\"newadmin123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.groupId").value(7))
                .andExpect(jsonPath("$.groupName").value("MyGroup"))
                .andReturn();

        String returnedToken = objectMapper.readTree(result.getResponse().getContentAsString())
                .get("token").asText();
        assertEquals(SESSION_VERSION + "-passphrase", jwtService.parse(returnedToken).get("sv", String.class));

        verify(groupService).changeAdminPassphrase(
                eq("MyGroup"),
                eq(7),
                argThat(dto -> "admin456".equals(dto.getAdminPassphrase())
                        && Integer.valueOf(101).equals(dto.getActorMemberId())
                        && "newadmin123".equals(dto.getNewAdminPassphrase())));
    }

    @Test
    void adminAddMemberUsesTokenGroupAndReturnsCreatedMember() throws Exception {
        GetMemberDTO created = new GetMemberDTO();
        created.setId(202);
        created.setGroupId(7);
        created.setDisplayName("Dana");
        when(groupService.addMemberAsAdmin(eq("MyGroup"), eq(7), any(AdminCreateMemberDTO.class)))
                .thenReturn(created);

        mockMvc.perform(post("/api/groups/MyGroup/admin/members")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adminPassphrase\":\"admin456\",\"actorMemberId\":101,"
                                + "\"displayName\":\"Dana\",\"timeZone\":\"Europe/London\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(202))
                .andExpect(jsonPath("$.displayName").value("Dana"));

        verify(groupService).addMemberAsAdmin(
                eq("MyGroup"),
                eq(7),
                argThat(dto -> "admin456".equals(dto.getAdminPassphrase())
                        && Integer.valueOf(101).equals(dto.getActorMemberId())
                        && "Dana".equals(dto.getDisplayName())));
    }

    @Test
    void adminRemoveMemberUsesTokenGroupAndMemberId() throws Exception {
        mockMvc.perform(delete("/api/groups/MyGroup/admin/members/202")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adminPassphrase\":\"admin456\",\"actorMemberId\":101}"))
                .andExpect(status().isNoContent());

        verify(groupService).removeMemberAsAdmin(
                eq("MyGroup"),
                eq(7),
                eq(202),
                argThat(dto -> "admin456".equals(dto.getAdminPassphrase())
                        && Integer.valueOf(101).equals(dto.getActorMemberId())));
    }

    @Test
    void adminDeleteGroupUsesTokenGroup() throws Exception {
        mockMvc.perform(delete("/api/groups/MyGroup/admin")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adminPassphrase\":\"admin456\",\"actorMemberId\":101}"))
                .andExpect(status().isNoContent());

        verify(groupService).deleteGroupAsAdmin(
                eq("MyGroup"),
                eq(7),
                argThat(dto -> "admin456".equals(dto.getAdminPassphrase())
                        && Integer.valueOf(101).equals(dto.getActorMemberId())));
    }

    @Test
    void adminCredentialChangesRequireAuthentication() throws Exception {
        mockMvc.perform(put("/api/groups/MyGroup/admin/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adminPassphrase\":\"admin456\",\"actorMemberId\":101,"
                                + "\"newPassword\":\"newpass123\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(put("/api/groups/MyGroup/admin/passphrase")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adminPassphrase\":\"admin456\",\"actorMemberId\":101,"
                                + "\"newAdminPassphrase\":\"newadmin123\"}"))
                .andExpect(status().isUnauthorized());
    }
}

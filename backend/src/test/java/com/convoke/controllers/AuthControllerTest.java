package com.convoke.controllers;

import com.convoke.config.AppConfig;
import com.convoke.config.SecurityConfig;
import com.convoke.models.groups.CreateGroupDTO;
import com.convoke.models.groups.GetGroupDTO;
import com.convoke.models.groups.GetGroupDetailDTO;
import com.convoke.models.groups.GetGroupNameAvailabilityDTO;
import com.convoke.models.members.CreateMemberDTO;
import com.convoke.models.members.GetMemberDTO;
import com.convoke.security.GroupPrincipal;
import com.convoke.security.JwtService;
import com.convoke.security.LoginThrottle;
import com.convoke.services.ActingMemberService;
import com.convoke.services.AuthService;
import com.convoke.services.ExceptionService;
import com.convoke.services.GroupDetailsService;
import com.convoke.services.GroupService;
import com.convoke.services.GroupSessionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.SecretKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AuthController.class, GroupController.class})
@Import({SecurityConfig.class, AuthService.class, JwtService.class, AppConfig.class,
        LoginThrottle.class, AuthControllerTest.ClockTestConfig.class})
@TestPropertySource(properties = {
        "convoke.jwt.secret=" + AuthControllerTest.SECRET,
        "convoke.jwt.expiration-days=30"
})
class AuthControllerTest {

    static final String SECRET = "3rs1PJDRvUbfiE69leG8gCWeTF1UL9BM/CRfKCIblfE=";
    static final String SESSION_VERSION = "33333333-3333-3333-3333-333333333333";
    static final String PASSWORD_HASH = new BCryptPasswordEncoder().encode("secret123");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MutableClock clock;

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

    // ------------------------------------------------------------------ login

    @Test
    void loginReturnsTokenForValidCredentials() throws Exception {
        String hash = new BCryptPasswordEncoder().encode("secret123");
        when(groupDetailsService.loadUserByUsername("mygroup"))
                .thenReturn(new GroupPrincipal(7, "MyGroup", hash, SESSION_VERSION));

        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"groupName\":\"mygroup\",\"password\":\"secret123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.groupId").value(7))
                .andExpect(jsonPath("$.groupName").value("MyGroup"))
                .andReturn();

        String token = objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
        assertEquals(SESSION_VERSION, jwtService.parse(token).get("sv", String.class));
    }

    @Test
    void loginReturns401ForWrongPassword() throws Exception {
        String hash = new BCryptPasswordEncoder().encode("secret123");
        when(groupDetailsService.loadUserByUsername("mygroup"))
                .thenReturn(new GroupPrincipal(7, "MyGroup", hash, SESSION_VERSION));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"groupName\":\"mygroup\",\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string("Invalid group name or password"));
    }

    @Test
    void loginReturns401ForUnknownGroup() throws Exception {
        when(groupDetailsService.loadUserByUsername("ghost"))
                .thenThrow(new UsernameNotFoundException("Group not found"));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"groupName\":\"ghost\",\"password\":\"secret123\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string("Invalid group name or password"));
    }

    @Test
    void loginReturns400WhenPasswordMissing() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"groupName\":\"mygroup\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void loginReturns429AfterRepeatedFailures() throws Exception {
        String group = "throttled-group";
        when(groupDetailsService.loadUserByUsername(group))
                .thenReturn(new GroupPrincipal(7, "ThrottledGroup", PASSWORD_HASH, SESSION_VERSION));

        for (int attempt = 1; attempt <= 5; attempt++) {
            login(group, "wrong-password").andExpect(status().isUnauthorized());
        }

        login(group, "wrong-password")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "30"))
                .andExpect(content().string("Too many failed attempts. Try again later."));
    }

    @Test
    void lockedGroupRejectsCorrectPasswordWith429() throws Exception {
        String group = "locked-correct-group";
        when(groupDetailsService.loadUserByUsername(group))
                .thenReturn(new GroupPrincipal(7, "LockedCorrectGroup", PASSWORD_HASH, SESSION_VERSION));

        for (int attempt = 1; attempt <= 5; attempt++) {
            login(group, "wrong-password").andExpect(status().isUnauthorized());
        }

        login(group, "secret123")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "30"));
    }

    @Test
    void lockExpiresAndLoginWorksAgain() throws Exception {
        String group = "expiring-group";
        when(groupDetailsService.loadUserByUsername(group))
                .thenReturn(new GroupPrincipal(7, "ExpiringGroup", PASSWORD_HASH, SESSION_VERSION));

        for (int attempt = 1; attempt <= 5; attempt++) {
            login(group, "wrong-password").andExpect(status().isUnauthorized());
        }
        login(group, "wrong-password").andExpect(status().isTooManyRequests());

        clock.advance(Duration.ofSeconds(31));

        login(group, "secret123")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    void successfulLoginResetsFailureCount() throws Exception {
        String group = "reset-group";
        when(groupDetailsService.loadUserByUsername(group))
                .thenReturn(new GroupPrincipal(7, "ResetGroup", PASSWORD_HASH, SESSION_VERSION));

        for (int attempt = 1; attempt <= 4; attempt++) {
            login(group, "wrong-password").andExpect(status().isUnauthorized());
        }

        login(group, "secret123").andExpect(status().isOk());

        for (int attempt = 1; attempt <= 4; attempt++) {
            login(group, "wrong-password").andExpect(status().isUnauthorized());
        }
    }

    @Test
    void throttleIsPerGroup() throws Exception {
        String lockedGroup = "group-locked";
        String openGroup = "group-open";
        when(groupDetailsService.loadUserByUsername(lockedGroup))
                .thenReturn(new GroupPrincipal(7, "GroupLocked", PASSWORD_HASH, SESSION_VERSION));
        when(groupDetailsService.loadUserByUsername(openGroup))
                .thenReturn(new GroupPrincipal(8, "GroupOpen", PASSWORD_HASH, SESSION_VERSION));

        for (int attempt = 1; attempt <= 5; attempt++) {
            login(lockedGroup, "wrong-password").andExpect(status().isUnauthorized());
        }
        login(lockedGroup, "wrong-password").andExpect(status().isTooManyRequests());

        login(openGroup, "secret123")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groupId").value(8));
    }

    @Test
    void unknownGroupIsThrottledLikeKnownGroup() throws Exception {
        String group = "unknown-throttle-group";
        when(groupDetailsService.loadUserByUsername(group))
                .thenThrow(new UsernameNotFoundException("Group not found"));

        for (int attempt = 1; attempt <= 5; attempt++) {
            login(group, "wrong-password")
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().string("Invalid group name or password"));
        }

        login(group, "wrong-password")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "30"))
                .andExpect(content().string("Too many failed attempts. Try again later."));
    }

    @Test
    void missingPasswordDoesNotCountAsAttempt() throws Exception {
        String group = "bad-request-group";
        when(groupDetailsService.loadUserByUsername(group))
                .thenReturn(new GroupPrincipal(7, "BadRequestGroup", PASSWORD_HASH, SESSION_VERSION));

        for (int attempt = 1; attempt <= 10; attempt++) {
            login(group, "").andExpect(status().isBadRequest());
        }

        login(group, "wrong-password").andExpect(status().isUnauthorized());
    }

    // --------------------------------------------------------------- protected

    @Test
    void protectedEndpointReturns401WithoutToken() throws Exception {
        mockMvc.perform(get("/api/groups/MyGroup"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void protectedEndpointReturns401WithInvalidToken() throws Exception {
        mockMvc.perform(get("/api/groups/MyGroup").header("Authorization", "Bearer not-a-real-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void protectedEndpointReturns401WithExpiredToken() throws Exception {
        mockMvc.perform(get("/api/groups/MyGroup").header("Authorization", "Bearer " + expiredToken()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void groupDetailUsesTheTokenGroupId() throws Exception {
        GetGroupDetailDTO detail = new GetGroupDetailDTO();
        detail.setId(7);
        detail.setName("MyGroup");
        GetMemberDTO member = new GetMemberDTO();
        member.setId(101);
        member.setGroupId(7);
        member.setDisplayName("Alice");
        detail.setMembers(List.of(member));
        detail.setEvents(List.of());

        when(groupService.getGroup("MyGroup", 7)).thenReturn(detail);

        mockMvc.perform(get("/api/groups/MyGroup")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(7))
                .andExpect(jsonPath("$.name").value("MyGroup"))
                .andExpect(jsonPath("$.members[0].id").value(101))
                .andExpect(jsonPath("$.members[0].displayName").value("Alice"))
                .andExpect(jsonPath("$.memberIds").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.adminPassphraseHash").doesNotExist())
                .andExpect(jsonPath("$.token").doesNotExist());

        verify(groupService).getGroup("MyGroup", 7);
    }

    @Test
    void addMemberUsesTheTokenGroupIdAndReturnsCreatedMember() throws Exception {
        GetMemberDTO created = new GetMemberDTO();
        created.setId(202);
        created.setGroupId(7);
        created.setDisplayName("Dana");
        created.setAvatar("default");

        when(groupService.addMember(eq("MyGroup"), eq(7), argThat(dto -> "Dana".equals(dto.getDisplayName()))))
                .thenReturn(created);

        mockMvc.perform(post("/api/groups/MyGroup/members")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Dana\",\"timeZone\":\"Europe/London\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(202))
                .andExpect(jsonPath("$.groupId").value(7))
                .andExpect(jsonPath("$.displayName").value("Dana"))
                .andExpect(jsonPath("$.avatar").value("default"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.adminPassphraseHash").doesNotExist())
                .andExpect(jsonPath("$.token").doesNotExist());
    }

    @Test
    void addMemberReturns401WithoutToken() throws Exception {
        mockMvc.perform(post("/api/groups/MyGroup/members")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Dana\",\"timeZone\":\"Europe/London\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void addMemberRejectsAnotherGroupsNameWithGeneric404() throws Exception {
        when(groupService.addMember(eq("OtherGroup"), eq(7), any(CreateMemberDTO.class)))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found"));

        mockMvc.perform(post("/api/groups/OtherGroup/members")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Dana\",\"timeZone\":\"Europe/London\"}"))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"))
                .andExpect(content().string(not(containsString("OtherGroup"))));
    }

    @Test
    void groupDetailReturnsNotFoundForAnotherGroupsName() throws Exception {
        when(groupService.getGroup("OtherGroup", 7))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found"));

        mockMvc.perform(get("/api/groups/OtherGroup")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION)))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"))
                .andExpect(content().string(not(containsString("OtherGroup"))));

        verify(groupService).getGroup("OtherGroup", 7);
    }

    @Test
    void groupListingIsNoLongerAvailable() throws Exception {
        mockMvc.perform(get("/api/groups")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup", SESSION_VERSION)))
                .andExpect(status().isNotFound())
                .andExpect(content().string(not(containsString("MyGroup"))))
                .andExpect(content().string(not(containsString("7"))));
    }

    // ---------------------------------------------------------------- public

    @Test
    void checkNameIsReachableWithoutToken() throws Exception {
        when(groupService.checkGroupName("mygroup"))
                .thenReturn(new GetGroupNameAvailabilityDTO("mygroup", true, false, "That name is already taken"));

        mockMvc.perform(get("/api/groups/check-name").param("name", "mygroup"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exists").value(true))
                .andExpect(jsonPath("$.available").value(false));
    }

    @Test
    void availableNameIsReachableWithoutToken() throws Exception {
        when(groupService.checkGroupName("AvailableGroup"))
                .thenReturn(new GetGroupNameAvailabilityDTO("AvailableGroup", false, true, "Name is available"));

        mockMvc.perform(get("/api/groups/check-name").param("name", "AvailableGroup"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exists").value(false))
                .andExpect(jsonPath("$.available").value(true));
    }

    @Test
    void createGroupIsReachableWithoutToken() throws Exception {
        GetMemberDTO member = new GetMemberDTO();
        member.setId(101);
        member.setGroupId(9);
        member.setDisplayName("Alice");

        GetGroupDTO created = new GetGroupDTO();
        created.setId(9);
        created.setName("NewGroup");
        created.setMembers(List.of(member));
        when(groupService.createGroup(any(CreateGroupDTO.class))).thenReturn(created);

        mockMvc.perform(post("/api/groups/create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"NewGroup\",\"password\":\"secret123\","
                                + "\"adminPassphrase\":\"admin456\","
                                + "\"members\":[{\"displayName\":\"Alice\",\"timeZone\":\"Europe/London\"}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(9))
                .andExpect(jsonPath("$.name").value("NewGroup"))
                .andExpect(jsonPath("$.members[0].displayName").value("Alice"))
                .andExpect(jsonPath("$.adminPassphrase").doesNotExist())
                .andExpect(jsonPath("$.adminPassphraseHash").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    private String expiredToken() {
        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(SECRET));
        long now = System.currentTimeMillis();

        return Jwts.builder()
                .subject("7")
                .claim("groupId", 7)
                .claim("groupName", "MyGroup")
                .issuedAt(new Date(now - 7_200_000))
                .expiration(new Date(now - 3_600_000))
                .signWith(key)
                .compact();
    }

    private ResultActions login(String groupName, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"groupName\":\"" + groupName + "\",\"password\":\"" + password + "\"}"));
    }

    @TestConfiguration
    static class ClockTestConfig {

        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        }
    }

    static final class MutableClock extends Clock {

        private Instant instant;

        MutableClock(Instant start) {
            this.instant = start;
        }

        void advance(Duration duration) {
            this.instant = this.instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}

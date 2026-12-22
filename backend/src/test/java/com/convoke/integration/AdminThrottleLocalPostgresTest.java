package com.convoke.integration;

import com.convoke.security.AdminThrottle;
import com.convoke.security.JwtService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(AdminThrottleLocalPostgresTest.ClockTestConfig.class)
@EnabledIfEnvironmentVariable(
        named = "CONVOKE_TEST_DB_URL",
        matches = "^jdbc:postgresql://.*/[^/?]+_test(?:\\?.*)?$")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_USER", matches = ".+")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_PASSWORD", matches = ".+")
class AdminThrottleLocalPostgresTest {

    private static final String TEST_SCHEMA = "public";
    private static final String DATABASE_NAME = databaseNameFromUrl(System.getenv("CONVOKE_TEST_DB_URL"));
    private static final String JWT_SECRET = "Y29udm9rZS10ZXN0LW9ubHktand0LXNlY3JldC0zMmI=";
    private static final String GROUP_PASSWORD = "Group12345";
    private static final String ADMIN_PASSPHRASE = "Admin12345";
    private static final int FREE_ATTEMPTS = 3;
    private static final String WRONG_PASSPHRASE = "Wrong12345";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private MutableClock clock;

    @Autowired
    private AdminThrottle adminThrottle;

    private final List<Integer> createdGroupIds = new ArrayList<>();

    private GroupFixture groupA;
    private GroupFixture groupB;

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("app.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("app.datasource.url", () -> System.getenv("CONVOKE_TEST_DB_URL"));
        registry.add("app.datasource.username", () -> System.getenv("CONVOKE_TEST_DB_USER"));
        registry.add("app.datasource.password", () -> System.getenv("CONVOKE_TEST_DB_PASSWORD"));
        registry.add("app.datasource.schema", () -> TEST_SCHEMA);
        registry.add("app.datasource.database-name", () -> DATABASE_NAME);
        registry.add("app.datasource.maxPoolSize", () -> "3");
        registry.add("app.datasource.flyway-migrate-on-startup", () -> "true");
        registry.add("app.datasource.flyway-clean-on-startup", () -> "false");
        registry.add("app.resolution.scheduler.enabled", () -> "false");
        registry.add("convoke.jwt.secret", () -> JWT_SECRET);
        registry.add("convoke.jwt.expiration-days", () -> "30");
    }

    @BeforeEach
    void createGroups() throws Exception {
        groupA = createGroup("CON46A");
        groupB = createGroup("CON46B");
    }

    @AfterEach
    void cleanUp() {
        for (Integer id : createdGroupIds) {
            adminThrottle.recordSuccess(id);
        }
        if (createdGroupIds.isEmpty()) {
            return;
        }
        MapSqlParameterSource params = new MapSqlParameterSource("ids", createdGroupIds);
        namedParameterJdbcTemplate.update("DELETE FROM groups WHERE id IN (:ids)", params);
        createdGroupIds.clear();
    }

    @Test
    void threeWrongPassphrasesReturn403AndTheFourthReturns429WithRetryAfter() throws Exception {
        String token = tokenFor(groupA);

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            MvcResult forbidden = verify(groupA, token, WRONG_PASSPHRASE)
                    .andExpect(status().isForbidden())
                    .andExpect(content().string("Incorrect admin passphrase"))
                    .andReturn();
            assertNoSensitiveDetails(forbidden, groupA, WRONG_PASSPHRASE, ADMIN_PASSPHRASE, GROUP_PASSWORD);
        }

        MvcResult throttled = verify(groupA, token, WRONG_PASSPHRASE)
                .andExpect(status().isTooManyRequests())
                .andExpect(content().string("Too many failed attempts. Try again later."))
                .andReturn();
        assertRetryAfter(throttled, 1, 60);
        assertNoSensitiveDetails(throttled, groupA, WRONG_PASSPHRASE, ADMIN_PASSPHRASE, GROUP_PASSWORD);
        assertThat(historyCount(groupA.groupId())).isZero();
        assertThat(memberCount(groupA.groupId())).isEqualTo(1);
    }

    @Test
    void failuresAcrossAllAdminEndpointsShareTheSameLockout() throws Exception {
        String token = tokenFor(groupA);

        verify(groupA, token, WRONG_PASSPHRASE).andExpect(status().isForbidden());
        rename(groupA, token, WRONG_PASSPHRASE, groupA.groupName() + "X")
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/groups/{name}/admin/members", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "actorMemberId", groupA.memberId(),
                                "displayName", "NeverAdded",
                                "timeZone", "Europe/London"))))
                .andExpect(status().isForbidden())
                .andExpect(content().string("Incorrect admin passphrase"));

        MvcResult passwordThrottled = changePassword(groupA, token, WRONG_PASSPHRASE, "Changed12345")
                .andExpect(status().isTooManyRequests())
                .andExpect(content().string("Too many failed attempts. Try again later."))
                .andReturn();
        assertRetryAfter(passwordThrottled, 1, 60);

        deleteGroup(groupA, token, WRONG_PASSPHRASE)
                .andExpect(status().isTooManyRequests())
                .andExpect(content().string("Too many failed attempts. Try again later."));

        assertThat(groupName(groupA.groupId())).isEqualTo(groupA.groupName());
        assertThat(groupExists(groupA.groupId())).isOne();
        assertThat(memberCount(groupA.groupId())).isEqualTo(1);
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void whileLockedCorrectPassphraseIsRejectedOnEveryAdminEndpointWithoutChanges() throws Exception {
        String token = tokenFor(groupA);
        lockGroupWithWrongPassphrases(groupA, token);

        verify(groupA, token, ADMIN_PASSPHRASE)
                .andExpect(status().isTooManyRequests())
                .andExpect(content().string("Too many failed attempts. Try again later."));
        rename(groupA, token, ADMIN_PASSPHRASE, groupA.groupName() + "R")
                .andExpect(status().isTooManyRequests());
        changePassword(groupA, token, ADMIN_PASSPHRASE, "Changed12345")
                .andExpect(status().isTooManyRequests());
        changePassphrase(groupA, token, ADMIN_PASSPHRASE, "NewAdmin12345")
                .andExpect(status().isTooManyRequests());
        addMember(groupA, token, ADMIN_PASSPHRASE, "NeverAdded")
                .andExpect(status().isTooManyRequests());
        removeMember(groupA, token, ADMIN_PASSPHRASE, groupA.memberId())
                .andExpect(status().isTooManyRequests());

        MvcResult deleteThrottled = deleteGroup(groupA, token, ADMIN_PASSPHRASE)
                .andExpect(status().isTooManyRequests())
                .andExpect(content().string("Too many failed attempts. Try again later."))
                .andReturn();
        assertRetryAfter(deleteThrottled, 1, 60);
        assertNoSensitiveDetails(deleteThrottled, groupA, ADMIN_PASSPHRASE, GROUP_PASSWORD);

        assertThat(groupName(groupA.groupId())).isEqualTo(groupA.groupName());
        assertThat(groupExists(groupA.groupId())).isOne();
        assertThat(memberCount(groupA.groupId())).isEqualTo(1);
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void lockExpiresWithTheClockAndASuccessfulVerificationResetsTheCounter() throws Exception {
        String token = tokenFor(groupA);
        lockGroupWithWrongPassphrases(groupA, token);

        verify(groupA, token, WRONG_PASSPHRASE).andExpect(status().isTooManyRequests());
        verify(groupA, token, ADMIN_PASSPHRASE).andExpect(status().isTooManyRequests());

        clock.advance(Duration.ofSeconds(60));

        verify(groupA, token, ADMIN_PASSPHRASE).andExpect(status().isNoContent());

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            verify(groupA, token, WRONG_PASSPHRASE).andExpect(status().isForbidden());
        }
        verify(groupA, token, WRONG_PASSPHRASE).andExpect(status().isTooManyRequests());
    }

    @Test
    void groupsAreIsolatedFromEachOther() throws Exception {
        String tokenA = tokenFor(groupA);
        String tokenB = tokenFor(groupB);
        lockGroupWithWrongPassphrases(groupA, tokenA);

        verify(groupA, tokenA, ADMIN_PASSPHRASE).andExpect(status().isTooManyRequests());
        verify(groupB, tokenB, WRONG_PASSPHRASE).andExpect(status().isForbidden());
        verify(groupB, tokenB, ADMIN_PASSPHRASE).andExpect(status().isNoContent());
        verify(groupA, tokenA, ADMIN_PASSPHRASE).andExpect(status().isTooManyRequests());
    }

    @Test
    void loginThrottlingAndAdminThrottlingAreIndependent() throws Exception {
        String tokenA = tokenFor(groupA);
        lockGroupWithWrongPassphrases(groupA, tokenA);

        login(groupA.groupName(), GROUP_PASSWORD).andExpect(status().isOk());
        verify(groupA, tokenA, ADMIN_PASSPHRASE).andExpect(status().isTooManyRequests());

        String wrongPassword = "WrongGroup12345";
        for (int attempt = 1; attempt <= 5; attempt++) {
            login(groupB.groupName(), wrongPassword).andExpect(status().isUnauthorized());
        }
        login(groupB.groupName(), wrongPassword)
                .andExpect(status().isTooManyRequests())
                .andExpect(content().string("Too many failed attempts. Try again later."));

        String tokenB = tokenFor(groupB);
        verify(groupB, tokenB, ADMIN_PASSPHRASE).andExpect(status().isNoContent());
    }

    @Test
    void correctPassphraseFlowsBehaveUnchangedAndAreNotSlowed() throws Exception {
        String token = tokenFor(groupA);
        String newName = groupA.groupName() + "NEW";

        long startedAt = System.nanoTime();
        for (int attempt = 1; attempt <= 5; attempt++) {
            verify(groupA, token, ADMIN_PASSPHRASE).andExpect(status().isNoContent());
        }
        rename(groupA, token, ADMIN_PASSPHRASE, newName)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groupName").value(newName))
                .andExpect(jsonPath("$.token").isNotEmpty());
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);

        assertThat(elapsedMillis).isLessThan(5_000L);
        assertThat(groupName(groupA.groupId())).isEqualTo(newName);
        assertThat(historyCount(groupA.groupId())).isEqualTo(1);
        assertThat(memberCount(groupA.groupId())).isEqualTo(1);
    }

    @Test
    void throttledAndRejectedMutationResponsesContainNoCredentialDetails() throws Exception {
        String token = tokenFor(groupA);
        String attemptedName = groupA.groupName() + "X";

        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            MvcResult forbidden = rename(groupA, token, WRONG_PASSPHRASE, attemptedName)
                    .andExpect(status().isForbidden())
                    .andExpect(content().string("Incorrect admin passphrase"))
                    .andReturn();
            assertNoSensitiveDetails(forbidden, groupA, WRONG_PASSPHRASE, ADMIN_PASSPHRASE, GROUP_PASSWORD);
        }

        MvcResult throttled = rename(groupA, token, WRONG_PASSPHRASE, attemptedName)
                .andExpect(status().isTooManyRequests())
                .andExpect(content().string("Too many failed attempts. Try again later."))
                .andReturn();
        assertRetryAfter(throttled, 1, 60);
        assertNoSensitiveDetails(throttled, groupA, WRONG_PASSPHRASE, ADMIN_PASSPHRASE, GROUP_PASSWORD);
        assertThat(groupName(groupA.groupId())).isEqualTo(groupA.groupName());
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    private void lockGroupWithWrongPassphrases(GroupFixture group, String token) throws Exception {
        for (int attempt = 1; attempt <= FREE_ATTEMPTS; attempt++) {
            verify(group, token, WRONG_PASSPHRASE).andExpect(status().isForbidden());
        }
    }

    private ResultActions verify(GroupFixture group, String token, String passphrase) throws Exception {
        return mockMvc.perform(post("/api/groups/{name}/admin/verify", group.groupName())
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(adminBody(passphrase, group.memberId())));
    }

    private ResultActions rename(GroupFixture group,
                                 String token,
                                 String passphrase,
                                 String newName) throws Exception {
        return mockMvc.perform(put("/api/groups/{name}/admin/name", group.groupName())
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(adminRenameBody(passphrase, group.memberId(), newName)));
    }

    private ResultActions changePassword(GroupFixture group,
                                         String token,
                                         String passphrase,
                                         String newPassword) throws Exception {
        return mockMvc.perform(put("/api/groups/{name}/admin/password", group.groupName())
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(adminPasswordBody(passphrase, group.memberId(), newPassword)));
    }

    private ResultActions changePassphrase(GroupFixture group,
                                           String token,
                                           String passphrase,
                                           String newAdminPassphrase) throws Exception {
        return mockMvc.perform(put("/api/groups/{name}/admin/passphrase", group.groupName())
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(adminPassphraseBody(passphrase, group.memberId(), newAdminPassphrase)));
    }

    private ResultActions addMember(GroupFixture group,
                                    String token,
                                    String passphrase,
                                    String displayName) throws Exception {
        return mockMvc.perform(post("/api/groups/{name}/admin/members", group.groupName())
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(adminCreateMemberBody(passphrase, group.memberId(), displayName)));
    }

    private ResultActions removeMember(GroupFixture group,
                                       String token,
                                       String passphrase,
                                       int memberId) throws Exception {
        return mockMvc.perform(delete("/api/groups/{name}/admin/members/{memberId}",
                        group.groupName(), memberId)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(adminBody(passphrase, group.memberId())));
    }

    private ResultActions deleteGroup(GroupFixture group, String token, String passphrase) throws Exception {
        return mockMvc.perform(delete("/api/groups/{name}/admin", group.groupName())
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(adminBody(passphrase, group.memberId())));
    }

    private ResultActions login(String groupName, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "groupName", groupName,
                        "password", password))));
    }

    private void assertRetryAfter(MvcResult result, long min, long max) {
        String retryAfter = result.getResponse().getHeader("Retry-After");
        assertThat(retryAfter).isNotNull();
        assertThat(Long.parseLong(retryAfter)).isBetween(min, max);
    }

    private void assertNoSensitiveDetails(MvcResult result, GroupFixture group, String... extraSecrets)
            throws Exception {
        String body = result.getResponse().getContentAsString();
        List<String> forbidden = new ArrayList<>(List.of(
                group.groupName(), group.memberName(), ADMIN_PASSPHRASE, "$2a$", "Hash"));
        forbidden.addAll(List.of(extraSecrets));

        for (String secret : forbidden) {
            assertThat(body).doesNotContain(secret);
        }
        assertThat(body).doesNotMatch(".*\\d.*");
        for (String headerName : result.getResponse().getHeaderNames()) {
            for (String headerValue : result.getResponse().getHeaders(headerName)) {
                if (headerValue == null) {
                    continue;
                }
                for (String secret : forbidden) {
                    assertThat(headerValue).doesNotContain(secret);
                }
            }
        }
    }

    private GroupFixture createGroup(String prefix) throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String groupName = prefix + "-" + suffix;
        String memberName = "Alice-" + suffix;

        MvcResult created = mockMvc.perform(post("/api/groups/create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", groupName,
                                "password", GROUP_PASSWORD,
                                "adminPassphrase", ADMIN_PASSPHRASE,
                                "members", List.of(Map.of("displayName", memberName, "timeZone", "Europe/London"))))))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode body = objectMapper.readTree(created.getResponse().getContentAsString());
        int groupId = body.get("id").asInt();
        int memberId = body.get("members").get(0).get("id").asInt();
        createdGroupIds.add(groupId);
        return new GroupFixture(groupId, groupName, memberId, memberName);
    }

    private String adminBody(String adminPassphrase, int actorMemberId) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "adminPassphrase", adminPassphrase,
                "actorMemberId", actorMemberId));
    }

    private String adminRenameBody(String adminPassphrase, int actorMemberId, String newName) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "adminPassphrase", adminPassphrase,
                "actorMemberId", actorMemberId,
                "newName", newName));
    }

    private String adminPasswordBody(String adminPassphrase, int actorMemberId, String newPassword) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "adminPassphrase", adminPassphrase,
                "actorMemberId", actorMemberId,
                "newPassword", newPassword));
    }

    private String adminPassphraseBody(String adminPassphrase,
                                       int actorMemberId,
                                       String newAdminPassphrase) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "adminPassphrase", adminPassphrase,
                "actorMemberId", actorMemberId,
                "newAdminPassphrase", newAdminPassphrase));
    }

    private String adminCreateMemberBody(String adminPassphrase,
                                         int actorMemberId,
                                         String displayName) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "adminPassphrase", adminPassphrase,
                "actorMemberId", actorMemberId,
                "displayName", displayName,
                "timeZone", "Europe/London"));
    }

    private String tokenFor(GroupFixture group) {
        return jwtService.issue(group.groupId(), group.groupName(),
                currentSessionVersion(group.groupId()));
    }

    private String currentSessionVersion(int groupId) {
        return namedParameterJdbcTemplate.queryForObject(
                "SELECT session_version::text FROM groups WHERE id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                String.class);
    }

    private String groupName(int groupId) {
        return namedParameterJdbcTemplate.queryForObject(
                "SELECT name FROM groups WHERE id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                String.class);
    }

    private int groupExists(int groupId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM groups WHERE id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                Integer.class);
        return count != null ? count : 0;
    }

    private int memberCount(int groupId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM members WHERE group_id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                Integer.class);
        return count != null ? count : 0;
    }

    private int historyCount(int groupId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM group_history WHERE group_id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                Integer.class);
        return count != null ? count : 0;
    }

    private static String databaseNameFromUrl(String url) {
        if (url == null) {
            return "convoke_test";
        }
        int queryIndex = url.indexOf('?');
        String withoutQuery = queryIndex >= 0 ? url.substring(0, queryIndex) : url;
        int slashIndex = withoutQuery.lastIndexOf('/');
        return slashIndex >= 0 ? withoutQuery.substring(slashIndex + 1) : "convoke_test";
    }

    private record GroupFixture(int groupId, String groupName, int memberId, String memberName) {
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

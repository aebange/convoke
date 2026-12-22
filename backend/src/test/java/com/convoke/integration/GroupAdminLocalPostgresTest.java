package com.convoke.integration;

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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(
        named = "CONVOKE_TEST_DB_URL",
        matches = "^jdbc:postgresql://.*/[^/?]+_test(?:\\?.*)?$")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_USER", matches = ".+")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_PASSWORD", matches = ".+")
class GroupAdminLocalPostgresTest {

    private static final String TEST_SCHEMA = "public";
    private static final String DATABASE_NAME = databaseNameFromUrl(System.getenv("CONVOKE_TEST_DB_URL"));
    private static final String JWT_SECRET = "Y29udm9rZS10ZXN0LW9ubHktand0LXNlY3JldC0zMmI=";
    private static final String GROUP_PASSWORD = "Group12345";
    private static final String ADMIN_PASSPHRASE = "Admin12345";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private ObjectMapper objectMapper;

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
        registry.add("convoke.auth.admin-throttle.free-attempts", () -> "50");
    }

    @BeforeEach
    void createGroups() throws Exception {
        groupA = createGroup("CON19A");
        groupB = createGroup("CON19B");
    }

    @Test
    void groupsHaveDistinctNonNullSessionVersions() {
        String versionA = currentSessionVersion(groupA.groupId());
        String versionB = currentSessionVersion(groupB.groupId());

        assertThat(versionA).isNotBlank();
        assertThat(versionB).isNotBlank();
        assertThat(versionA).isNotEqualTo(versionB);
    }

    @AfterEach
    void deleteCreatedGroups() {
        if (createdGroupIds.isEmpty()) {
            return;
        }

        MapSqlParameterSource params = new MapSqlParameterSource("ids", createdGroupIds);
        namedParameterJdbcTemplate.update("DELETE FROM groups WHERE id IN (:ids)", params);
        createdGroupIds.clear();
    }

    @Test
    void verifyAdminAcceptsCorrectPassphraseAndSameGroupActor() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());

        MvcResult result = mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, groupA.memberId())))
                .andExpect(status().isNoContent())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body)
                .doesNotContain(ADMIN_PASSPHRASE)
                .doesNotContain(GROUP_PASSWORD)
                .doesNotContain("Hash");
        assertThat(historyCount(groupA.groupId())).isZero();
        assertThat(memberCount(groupA.groupId())).isEqualTo(1);
    }

    @Test
    void verifyAdminRejectsIncorrectAndMissingPassphrasesWithoutWrites() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());

        MvcResult wrong = mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody("Wrong12345", groupA.memberId())))
                .andExpect(status().isForbidden())
                .andExpect(content().string("Incorrect admin passphrase"))
                .andReturn();

        mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("actorMemberId", groupA.memberId()))))
                .andExpect(status().isForbidden())
                .andExpect(content().string("Incorrect admin passphrase"));

        mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody("   ", groupA.memberId())))
                .andExpect(status().isForbidden())
                .andExpect(content().string("Incorrect admin passphrase"));

        assertThat(wrong.getResponse().getContentAsString())
                .doesNotContain("Wrong12345")
                .doesNotContain(ADMIN_PASSPHRASE)
                .doesNotContain("Hash");
        assertThat(historyCount(groupA.groupId())).isZero();
        assertThat(memberCount(groupA.groupId())).isEqualTo(1);
    }

    @Test
    void verifyAdminRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, groupA.memberId())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void verifyAdminRejectsAnotherGroupsPathWithGeneric404() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());

        MvcResult result = mockMvc.perform(post("/api/groups/{name}/admin/verify", groupB.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, groupA.memberId())))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"))
                .andReturn();

        assertThat(result.getResponse().getContentAsString())
                .doesNotContain(groupB.groupName())
                .doesNotContain(String.valueOf(groupB.groupId()));
    }

    @Test
    void verifyAdminRejectsActorFromAnotherGroup() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());

        mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, groupB.memberId())))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Invalid acting member"));

        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void verifyAdminRejectsMissingActor() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());

        mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("adminPassphrase", ADMIN_PASSPHRASE))))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Acting member is required"));
    }

    @Test
    void renameGroupReturnsFreshTokenAndKeepsGroupPasswordLogin() throws Exception {
        String oldToken = tokenFor(groupA.groupId(), groupA.groupName());
        String newName = groupA.groupName() + "NEW";

        MvcResult renamed = mockMvc.perform(put("/api/groups/{name}/admin/name", groupA.groupName())
                        .header("Authorization", "Bearer " + oldToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminRenameBody(ADMIN_PASSPHRASE, groupA.memberId(), newName)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groupId").value(groupA.groupId()))
                .andExpect(jsonPath("$.groupName").value(newName))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();

        String newToken = objectMapper.readTree(renamed.getResponse().getContentAsString())
                .get("token").asText();
        assertThat(newToken).isNotEqualTo(oldToken);
        assertThat(jwtService.parse(newToken).get("sv", String.class))
                .isNotEqualTo(jwtService.parse(oldToken).get("sv", String.class))
                .isEqualTo(currentSessionVersion(groupA.groupId()));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(newName, GROUP_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groupName").value(newName));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(groupA.groupName(), GROUP_PASSWORD)))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/groups/{name}", newName)
                        .header("Authorization", "Bearer " + newToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(newName));

        mockMvc.perform(get("/api/groups/{name}", groupA.groupName())
                        .header("Authorization", "Bearer " + oldToken))
                .andExpect(status().isUnauthorized());

        Map<String, Object> entry = onlyHistoryEntry(groupA.groupId());
        assertThat(entry.get("actor_name")).isEqualTo(groupA.memberName());
        assertThat(entry.get("action")).isEqualTo("GROUP_RENAMED");
        assertThat(entry.get("details"))
                .isEqualTo("Renamed group from " + groupA.groupName() + " to " + newName);
        assertThat(entry.get("created_at")).isNotNull();
        assertHistoryApiEntry(newName, newToken, "GROUP_RENAMED", groupA.memberName());
    }

    @Test
    void caseOnlyRenameSucceedsAndExcludesCurrentGroupFromAvailability() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        String caseOnlyName = groupA.groupName().toUpperCase(Locale.ROOT);

        mockMvc.perform(put("/api/groups/{name}/admin/name", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminRenameBody(ADMIN_PASSPHRASE, groupA.memberId(), caseOnlyName)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groupName").value(caseOnlyName));

        assertThat(groupName(groupA.groupId())).isEqualTo(caseOnlyName);
        assertThat(historyCount(groupA.groupId())).isEqualTo(1);
    }

    @Test
    void aDifferentOrdinaryMemberCanPerformAnAdminAction() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        String secondName = "Second-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        int secondMemberId = addMemberDirect(groupA.groupId(), secondName);
        String newName = groupA.groupName() + "SECOND";

        mockMvc.perform(put("/api/groups/{name}/admin/name", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminRenameBody(ADMIN_PASSPHRASE, secondMemberId, newName)))
                .andExpect(status().isOk());

        Map<String, Object> entry = onlyHistoryEntry(groupA.groupId());
        assertThat(entry.get("actor_name")).isEqualTo(secondName);
        assertThat(entry.get("action")).isEqualTo("GROUP_RENAMED");
    }

    @Test
    void renameGroupRejectsDuplicateNameWithoutChangingGroupOrHistory() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());

        mockMvc.perform(put("/api/groups/{name}/admin/name", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminRenameBody(ADMIN_PASSPHRASE, groupA.memberId(), groupB.groupName())))
                .andExpect(status().isConflict())
                .andExpect(content().string("A group with that name already exists"));

        assertThat(groupName(groupA.groupId())).isEqualTo(groupA.groupName());
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void changeGroupPasswordUpdatesLoginAndRecordsHistory() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        String newPassword = "Changed12345";

        MvcResult changed = mockMvc.perform(put("/api/groups/{name}/admin/password", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminPasswordBody(ADMIN_PASSPHRASE, groupA.memberId(), newPassword)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();
        String newToken = objectMapper.readTree(changed.getResponse().getContentAsString())
                .get("token").asText();

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(groupA.groupName(), GROUP_PASSWORD)))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(groupA.groupName(), newPassword)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/auth/session")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/auth/session")
                        .header("Authorization", "Bearer " + newToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + newToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, groupA.memberId())))
                .andExpect(status().isNoContent());

        Map<String, Object> entry = onlyHistoryEntry(groupA.groupId());
        assertThat(entry.get("actor_name")).isEqualTo(groupA.memberName());
        assertThat(entry.get("action")).isEqualTo("GROUP_PASSWORD_CHANGED");
        assertThat(entry.get("details")).isEqualTo("Changed the group password");
        assertThat(entry.get("created_at")).isNotNull();
        assertThat(String.valueOf(entry.get("details")))
                .doesNotContain(GROUP_PASSWORD)
                .doesNotContain(newPassword)
                .doesNotContain("$2a$");
        assertHistoryApiEntry(groupA.groupName(), newToken, "GROUP_PASSWORD_CHANGED", groupA.memberName());
    }

    @Test
    void changeAdminPassphraseReplacesOnlyTheAdminPassphrase() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        String newAdminPassphrase = "NewAdmin12345";

        MvcResult changed = mockMvc.perform(put("/api/groups/{name}/admin/passphrase", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminPassphraseBody(ADMIN_PASSPHRASE, groupA.memberId(), newAdminPassphrase)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();
        String newToken = objectMapper.readTree(changed.getResponse().getContentAsString())
                .get("token").asText();

        mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, groupA.memberId())))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + newToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, groupA.memberId())))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + newToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(newAdminPassphrase, groupA.memberId())))
                .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(groupA.groupName(), GROUP_PASSWORD)))
                .andExpect(status().isOk());

        Map<String, Object> entry = onlyHistoryEntry(groupA.groupId());
        assertThat(entry.get("actor_name")).isEqualTo(groupA.memberName());
        assertThat(entry.get("action")).isEqualTo("ADMIN_PASSPHRASE_CHANGED");
        assertThat(entry.get("details")).isEqualTo("Changed the admin passphrase");
        assertThat(entry.get("created_at")).isNotNull();
        assertThat(String.valueOf(entry.get("details")))
                .doesNotContain(ADMIN_PASSPHRASE)
                .doesNotContain(newAdminPassphrase)
                .doesNotContain("$2a$");
        assertHistoryApiEntry(groupA.groupName(), newToken, "ADMIN_PASSPHRASE_CHANGED", groupA.memberName());
    }

    @Test
    void invalidReplacementSecretsAreRejectedWithoutHistory() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());

        mockMvc.perform(put("/api/groups/{name}/admin/password", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminPasswordBody(ADMIN_PASSPHRASE, groupA.memberId(), "nodigits")))
                .andExpect(status().isBadRequest());

        mockMvc.perform(put("/api/groups/{name}/admin/passphrase", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminPassphraseBody(ADMIN_PASSPHRASE, groupA.memberId(), "nodigits")))
                .andExpect(status().isBadRequest());

        assertThat(historyCount(groupA.groupId())).isZero();

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(groupA.groupName(), GROUP_PASSWORD)))
                .andExpect(status().isOk());
    }

    @Test
    void allAdminMutationsRejectWrongPassphraseWithoutSideEffects() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        String wrong = "Wrong12345";

        mockMvc.perform(put("/api/groups/{name}/admin/name", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminRenameBody(wrong, groupA.memberId(), groupA.groupName() + "X")))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/groups/{name}/admin/password", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminPasswordBody(wrong, groupA.memberId(), "Changed12345")))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/groups/{name}/admin/passphrase", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminPassphraseBody(wrong, groupA.memberId(), "NewAdmin12345")))
                .andExpect(status().isForbidden());

        assertThat(groupName(groupA.groupId())).isEqualTo(groupA.groupName());
        assertThat(historyCount(groupA.groupId())).isZero();

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(groupA.groupName(), GROUP_PASSWORD)))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/groups/{name}/admin/verify", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, groupA.memberId())))
                .andExpect(status().isNoContent());
    }

    @Test
    void historyFailureRollsBackRename() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String functionName = "forced_admin_history_failure_" + suffix;
        String triggerName = "forced_admin_history_failure_" + suffix;
        String newName = groupA.groupName() + "ROLLBACK";

        namedParameterJdbcTemplate.getJdbcTemplate().execute("""
                CREATE FUNCTION %s() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'forced history failure';
                END;
                $$
                """.formatted(functionName));
        namedParameterJdbcTemplate.getJdbcTemplate().execute(
                "CREATE TRIGGER " + triggerName
                        + " BEFORE INSERT ON group_history FOR EACH ROW EXECUTE FUNCTION "
                        + functionName + "()");

        try {
            mockMvc.perform(put("/api/groups/{name}/admin/name", groupA.groupName())
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(adminRenameBody(ADMIN_PASSPHRASE, groupA.memberId(), newName)))
                    .andExpect(status().is5xxServerError());
        } finally {
            namedParameterJdbcTemplate.getJdbcTemplate().execute(
                    "DROP TRIGGER IF EXISTS " + triggerName + " ON group_history");
            namedParameterJdbcTemplate.getJdbcTemplate().execute(
                    "DROP FUNCTION IF EXISTS " + functionName + "()");
        }

        assertThat(groupName(groupA.groupId())).isEqualTo(groupA.groupName());
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void adminAddMemberPersistsAndAttributesHistoryToActingMember() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        String addedName = "Dana-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);

        mockMvc.perform(post("/api/groups/{name}/admin/members", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminCreateMemberBody(ADMIN_PASSPHRASE, groupA.memberId(), addedName)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.displayName").value(addedName))
                .andExpect(jsonPath("$.timeZone").value("Europe/London"));

        assertThat(memberCount(groupA.groupId())).isEqualTo(2);
        Map<String, Object> entry = onlyHistoryEntry(groupA.groupId());
        assertThat(entry.get("actor_name")).isEqualTo(groupA.memberName());
        assertThat(entry.get("action")).isEqualTo("MEMBER_ADDED");
        assertThat(entry.get("details")).isEqualTo("Added " + addedName);
    }

    @Test
    void adminAddMemberRejectsInvalidTimeZone() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());

        mockMvc.perform(post("/api/groups/{name}/admin/members", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "adminPassphrase", ADMIN_PASSPHRASE,
                                "actorMemberId", groupA.memberId(),
                                "displayName", "Dana-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8),
                                "timeZone", "GMT+2"))))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Invalid timezone"));

        assertThat(memberCount(groupA.groupId())).isEqualTo(1);
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void adminRemoveMemberDeletesTheMemberAndRecordsHistory() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        String removedName = "Remove-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        int removedMemberId = addMemberDirect(groupA.groupId(), removedName);

        mockMvc.perform(delete("/api/groups/{name}/admin/members/{memberId}", groupA.groupName(), removedMemberId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, groupA.memberId())))
                .andExpect(status().isNoContent());

        assertThat(memberCount(groupA.groupId())).isEqualTo(1);
        Map<String, Object> entry = onlyHistoryEntry(groupA.groupId());
        assertThat(entry.get("actor_name")).isEqualTo(groupA.memberName());
        assertThat(entry.get("action")).isEqualTo("MEMBER_REMOVED");
        assertThat(entry.get("details")).isEqualTo("Removed " + removedName);
    }

    @Test
    void adminCannotRemoveTheActingMember() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());

        mockMvc.perform(delete("/api/groups/{name}/admin/members/{memberId}", groupA.groupName(), groupA.memberId())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, groupA.memberId())))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("The acting member cannot be removed"));

        assertThat(memberCount(groupA.groupId())).isEqualTo(1);
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void adminCannotRemoveMemberWhoCreatedEvents() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        String removedName = "EventOwner-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        int removedMemberId = addMemberDirect(groupA.groupId(), removedName);
        createEventDirect(groupA.groupId(), removedMemberId, "Event-" + removedName);

        mockMvc.perform(delete("/api/groups/{name}/admin/members/{memberId}", groupA.groupName(), removedMemberId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, groupA.memberId())))
                .andExpect(status().isConflict())
                .andExpect(content().string("Member cannot be removed while they have events"));

        assertThat(memberCount(groupA.groupId())).isEqualTo(2);
        assertThat(eventCount(groupA.groupId())).isEqualTo(1);
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void adminDeleteGroupRemovesMembersEventsAndHistory() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        createEventDirect(groupA.groupId(), groupA.memberId(), "Delete-" + groupA.groupName());
        mockMvc.perform(post("/api/groups/{name}/admin/members", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminCreateMemberBody(
                                ADMIN_PASSPHRASE,
                                groupA.memberId(),
                                "BeforeDelete-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8))))
                .andExpect(status().isCreated());

        mockMvc.perform(delete("/api/groups/{name}/admin", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody(ADMIN_PASSPHRASE, groupA.memberId())))
                .andExpect(status().isNoContent());

        assertThat(groupExists(groupA.groupId())).isZero();
        assertThat(eventCount(groupA.groupId())).isZero();
        assertThat(memberCount(groupA.groupId())).isZero();
        assertThat(historyCount(groupA.groupId())).isZero();

        mockMvc.perform(get("/api/groups/{name}", groupA.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void membershipAndDeleteOperationsRejectWrongOrMissingPassphraseWithoutSideEffects() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        String removedName = "Safe-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        int targetId = addMemberDirect(groupA.groupId(), removedName);
        createEventDirect(groupA.groupId(), groupA.memberId(), "Preserve-" + groupA.groupName());

        mockMvc.perform(post("/api/groups/{name}/admin/members", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminCreateMemberBody("Wrong12345", groupA.memberId(), "NeverAdded")))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/groups/{name}/admin/members/{memberId}", groupA.groupName(), targetId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody("Wrong12345", groupA.memberId())))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/groups/{name}/admin", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBody("Wrong12345", groupA.memberId())))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/groups/{name}/admin/members", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "actorMemberId", groupA.memberId(),
                                "displayName", "NeverAdded",
                                "timeZone", "Europe/London"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/groups/{name}/admin/members/{memberId}", groupA.groupName(), targetId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("actorMemberId", groupA.memberId()))))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/groups/{name}/admin", groupA.groupName())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("actorMemberId", groupA.memberId()))))
                .andExpect(status().isForbidden());

        assertThat(groupExists(groupA.groupId())).isOne();
        assertThat(memberCount(groupA.groupId())).isEqualTo(2);
        assertThat(eventCount(groupA.groupId())).isEqualTo(1);
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void historyFailureRollsBackGroupDeletion() throws Exception {
        String token = tokenFor(groupA.groupId(), groupA.groupName());
        createEventDirect(groupA.groupId(), groupA.memberId(), "Rollback-" + groupA.groupName());
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String functionName = "forced_delete_history_failure_" + suffix;
        String triggerName = "forced_delete_history_failure_" + suffix;

        namedParameterJdbcTemplate.getJdbcTemplate().execute("""
                CREATE FUNCTION %s() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'forced history failure';
                END;
                $$
                """.formatted(functionName));
        namedParameterJdbcTemplate.getJdbcTemplate().execute(
                "CREATE TRIGGER " + triggerName
                        + " BEFORE INSERT ON group_history FOR EACH ROW EXECUTE FUNCTION "
                        + functionName + "()");

        try {
            mockMvc.perform(delete("/api/groups/{name}/admin", groupA.groupName())
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(adminBody(ADMIN_PASSPHRASE, groupA.memberId())))
                    .andExpect(status().is5xxServerError());
        } finally {
            namedParameterJdbcTemplate.getJdbcTemplate().execute(
                    "DROP TRIGGER IF EXISTS " + triggerName + " ON group_history");
            namedParameterJdbcTemplate.getJdbcTemplate().execute(
                    "DROP FUNCTION IF EXISTS " + functionName + "()");
        }

        assertThat(groupExists(groupA.groupId())).isOne();
        assertThat(memberCount(groupA.groupId())).isEqualTo(1);
        assertThat(eventCount(groupA.groupId())).isEqualTo(1);
        assertThat(historyCount(groupA.groupId())).isZero();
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

    private String loginBody(String groupName, String password) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "groupName", groupName,
                "password", password));
    }

    private String adminCreateMemberBody(String adminPassphrase, int actorMemberId, String displayName) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "adminPassphrase", adminPassphrase,
                "actorMemberId", actorMemberId,
                "displayName", displayName,
                "timeZone", "Europe/London"));
    }

    private int createEventDirect(int groupId, int createdBy, String title) {
        Integer eventId = namedParameterJdbcTemplate.queryForObject("""
                        INSERT INTO events (group_id, created_by, title, description, status)
                        VALUES (:groupId, :createdBy, :title, 'test event', 'PROPOSED')
                        RETURNING id
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", groupId)
                        .addValue("createdBy", createdBy)
                        .addValue("title", title),
                Integer.class);
        assertThat(eventId).isNotNull();
        return eventId;
    }

    private int eventCount(int groupId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM events WHERE group_id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                Integer.class);
        return count != null ? count : 0;
    }

    private int groupExists(int groupId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM groups WHERE id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                Integer.class);
        return count != null ? count : 0;
    }

    private String groupName(int groupId) {
        return namedParameterJdbcTemplate.queryForObject(
                "SELECT name FROM groups WHERE id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                String.class);
    }

    private Map<String, Object> onlyHistoryEntry(int groupId) {
        List<Map<String, Object>> entries = namedParameterJdbcTemplate.queryForList("""
                        SELECT actor_name, action, details, created_at
                        FROM group_history
                        WHERE group_id = :groupId
                        ORDER BY id ASC
                        """,
                new MapSqlParameterSource("groupId", groupId));
        assertThat(entries).hasSize(1);
        return entries.get(0);
    }

    private void assertHistoryApiEntry(String groupName,
                                       String token,
                                       String action,
                                       String actorName) throws Exception {
        mockMvc.perform(get("/api/groups/{name}/history", groupName)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].action").value(action))
                .andExpect(jsonPath("$[0].actorName").value(actorName))
                .andExpect(jsonPath("$[0].createdAt").isNotEmpty());
    }

    private int addMemberDirect(int groupId, String displayName) {
        Integer memberId = namedParameterJdbcTemplate.queryForObject("""
                        INSERT INTO members (group_id, display_name, avatar, time_zone)
                        VALUES (:groupId, :displayName, 'default', 'UTC')
                        RETURNING id
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", groupId)
                        .addValue("displayName", displayName),
                Integer.class);
        assertThat(memberId).isNotNull();
        return memberId;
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


    private String tokenFor(int groupId, String groupName) {
        return jwtService.issue(groupId, groupName, currentSessionVersion(groupId));
    }

    private String currentSessionVersion(int groupId) {
        return namedParameterJdbcTemplate.queryForObject(
                "SELECT session_version::text FROM groups WHERE id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                String.class);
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
}

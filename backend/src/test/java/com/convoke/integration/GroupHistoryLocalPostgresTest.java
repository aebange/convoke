package com.convoke.integration;

import com.convoke.models.history.GroupHistoryAction;
import com.convoke.services.GroupHistoryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@EnabledIfEnvironmentVariable(
        named = "CONVOKE_TEST_DB_URL",
        matches = "^jdbc:postgresql://.*/[^/?]+_test(?:\\?.*)?$")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_USER", matches = ".+")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_PASSWORD", matches = ".+")
class GroupHistoryLocalPostgresTest {

    private static final String TEST_SCHEMA = "public";
    private static final String DATABASE_NAME = databaseNameFromUrl(System.getenv("CONVOKE_TEST_DB_URL"));
    private static final String JWT_SECRET = "Y29udm9rZS10ZXN0LW9ubHktand0LXNlY3JldC0zMmI=";

    @Autowired
    private GroupHistoryService groupHistoryService;

    @Autowired
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate transactionTemplate;
    private final List<Integer> createdGroupIds = new ArrayList<>();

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
        registry.add("convoke.jwt.secret", () -> JWT_SECRET);
        registry.add("convoke.jwt.expiration-days", () -> "30");
    }

    @BeforeEach
    void setUpTransactionTemplate() {
        transactionTemplate = new TransactionTemplate(transactionManager);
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
    void recordsActorSnapshotActionDetailsAndTimestampInRealDatabase() {
        GroupFixture group = createGroupWithMember("Alice");
        LocalDateTime before = LocalDateTime.now().minusSeconds(1);

        transactionTemplate.executeWithoutResult(status ->
                groupHistoryService.record(
                        group.groupId(), group.memberId(), GroupHistoryAction.MEMBER_ADDED, "Added Alice"));

        Map<String, Object> entry = onlyHistoryEntry(group.groupId());
        assertThat(entry.get("actor_name")).isEqualTo(group.memberName());
        assertThat(entry.get("action")).isEqualTo("MEMBER_ADDED");
        assertThat(entry.get("details")).isEqualTo("Added Alice");
        assertThat(((Number) entry.get("actor_member_id")).intValue()).isEqualTo(group.memberId());

        Timestamp createdAt = (Timestamp) entry.get("created_at");
        assertThat(createdAt).isNotNull();
        assertThat(createdAt.toLocalDateTime()).isAfter(before);

        namedParameterJdbcTemplate.update(
                "DELETE FROM members WHERE id = :memberId",
                new MapSqlParameterSource("memberId", group.memberId()));

        Map<String, Object> afterMemberDeletion = onlyHistoryEntry(group.groupId());
        assertThat(afterMemberDeletion.get("actor_member_id")).isNull();
        assertThat(afterMemberDeletion.get("actor_name")).isEqualTo(group.memberName());
    }

    @Test
    void recordsNullDetailsInRealDatabase() {
        GroupFixture group = createGroupWithMember("Alice");

        transactionTemplate.executeWithoutResult(status ->
                groupHistoryService.record(
                        group.groupId(), group.memberId(), GroupHistoryAction.MEMBER_ADDED, null));

        Map<String, Object> entry = onlyHistoryEntry(group.groupId());
        assertThat(entry.get("details")).isNull();
        assertThat(entry.get("actor_name")).isEqualTo(group.memberName());
    }

    @Test
    void rejectsActorFromAnotherGroupWithoutWritingHistory() {
        GroupFixture groupA = createGroupWithMember("Alice");
        GroupFixture groupB = createGroupWithMember("Bob");

        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status ->
                groupHistoryService.record(
                        groupA.groupId(), groupB.memberId(), GroupHistoryAction.MEMBER_ADDED, null)))
                .isInstanceOf(ResponseStatusException.class);

        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void refusesToRecordOutsideCallerTransaction() {
        GroupFixture group = createGroupWithMember("Alice");

        assertThatThrownBy(() -> groupHistoryService.record(
                group.groupId(), group.memberId(), GroupHistoryAction.MEMBER_ADDED, null))
                .isInstanceOf(IllegalTransactionStateException.class);

        assertThat(historyCount(group.groupId())).isZero();
    }

    @Test
    void historyFailureRollsBackTheCallersBusinessMutation() {
        GroupFixture groupA = createGroupWithMember("Alice");
        GroupFixture groupB = createGroupWithMember("Bob");
        String extraMemberName = "Extra-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);

        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> {
            namedParameterJdbcTemplate.update("""
                            INSERT INTO members (group_id, display_name, avatar)
                            VALUES (:groupId, :displayName, 'default')
                            """,
                    new MapSqlParameterSource()
                            .addValue("groupId", groupA.groupId())
                            .addValue("displayName", extraMemberName));

            groupHistoryService.record(
                    groupA.groupId(), groupB.memberId(), GroupHistoryAction.MEMBER_ADDED, null);
        })).isInstanceOf(ResponseStatusException.class);

        Integer memberCount = namedParameterJdbcTemplate.queryForObject("""
                        SELECT count(*)
                        FROM members
                        WHERE group_id = :groupId
                          AND display_name = :displayName
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", groupA.groupId())
                        .addValue("displayName", extraMemberName),
                Integer.class);
        assertThat(memberCount).isZero();
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    private GroupFixture createGroupWithMember(String memberName) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String uniqueMemberName = memberName + "-" + suffix;

        Integer groupId = namedParameterJdbcTemplate.queryForObject("""
                        INSERT INTO groups (name, password_hash, admin_passphrase_hash)
                        VALUES (:name, :passwordHash, :adminPassphraseHash)
                        RETURNING id
                        """,
                new MapSqlParameterSource()
                        .addValue("name", "CON23-" + suffix)
                        .addValue("passwordHash", "$2a$10$test-only-group-password-hash")
                        .addValue("adminPassphraseHash", "$2a$10$test-only-admin-passphrase-hash"),
                Integer.class);
        assertThat(groupId).isNotNull();
        createdGroupIds.add(groupId);

        Integer memberId = namedParameterJdbcTemplate.queryForObject("""
                        INSERT INTO members (group_id, display_name, avatar)
                        VALUES (:groupId, :displayName, 'default')
                        RETURNING id
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", groupId)
                        .addValue("displayName", uniqueMemberName),
                Integer.class);
        assertThat(memberId).isNotNull();

        return new GroupFixture(groupId, memberId, uniqueMemberName);
    }

    private Map<String, Object> onlyHistoryEntry(int groupId) {
        List<Map<String, Object>> entries = namedParameterJdbcTemplate.queryForList("""
                        SELECT actor_member_id, actor_name, action, details, created_at
                        FROM group_history
                        WHERE group_id = :groupId
                        ORDER BY id ASC
                        """,
                new MapSqlParameterSource("groupId", groupId));
        assertThat(entries).hasSize(1);
        return entries.get(0);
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

    private record GroupFixture(int groupId, int memberId, String memberName) {
    }
}

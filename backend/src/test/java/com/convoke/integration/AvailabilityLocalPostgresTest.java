package com.convoke.integration;

import com.convoke.models.availability.AvailabilityKind;
import com.convoke.models.availability.AvailabilityStatus;
import com.convoke.models.availability.GetAvailabilityDTO;
import com.convoke.models.availability.SaveAvailabilityDTO;
import com.convoke.models.members.ActingMember;
import com.convoke.services.AvailabilityService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(
        named = "CONVOKE_TEST_DB_URL",
        matches = "^jdbc:postgresql://.*/[^/?]+_test(?:\\?.*)?$")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_USER", matches = ".+")
@EnabledIfEnvironmentVariable(named = "CONVOKE_TEST_DB_PASSWORD", matches = ".+")
class AvailabilityLocalPostgresTest {

    private static final String TEST_SCHEMA = "public";
    private static final String DATABASE_NAME = databaseNameFromUrl(System.getenv("CONVOKE_TEST_DB_URL"));
    private static final String JWT_SECRET = "Y29udm9rZS10ZXN0LW9ubHktand0LXNlY3JldC0zMmI=";

    @Autowired
    private AvailabilityService availabilityService;

    @Autowired
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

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
        registry.add("app.resolution.scheduler.enabled", () -> "false");
        registry.add("convoke.jwt.secret", () -> JWT_SECRET);
        registry.add("convoke.jwt.expiration-days", () -> "30");
    }

    @AfterEach
    void deleteCreatedGroups() {
        if (createdGroupIds.isEmpty()) {
            return;
        }
        namedParameterJdbcTemplate.update(
                "DELETE FROM groups WHERE id IN (:ids)",
                new MapSqlParameterSource("ids", createdGroupIds));
        createdGroupIds.clear();
    }

    @Test
    void createsAndReadsBackDayBlockAndWeeklyEntries() {
        GroupFixture group = createGroupWithMember("Alice");
        LocalDate day = LocalDate.now().plusDays(10);
        LocalDate blockDate = day.plusDays(1);

        GetAvailabilityDTO dayEntry = availabilityService.create(
                group.groupId(), group.memberId(), dayDto(day, AvailabilityStatus.FREE), actor(group));
        GetAvailabilityDTO blockEntry = availabilityService.create(
                group.groupId(), group.memberId(),
                blockDto(blockDate, LocalTime.of(9, 0), LocalTime.of(12, 0), AvailabilityStatus.BUSY),
                actor(group));
        GetAvailabilityDTO weeklyEntry = availabilityService.create(
                group.groupId(), group.memberId(), weeklyDto(3, null, null, AvailabilityStatus.FREE), actor(group));

        assertThat(dayEntry.getId()).isPositive();
        assertThat(dayEntry.getKind()).isEqualTo(AvailabilityKind.DAY);
        assertThat(dayEntry.getMemberId()).isEqualTo(group.memberId());
        assertThat(dayEntry.getDisplayName()).isEqualTo(group.memberName());

        List<GetAvailabilityDTO> entries = availabilityService.list(
                group.groupId(), day.minusDays(1), blockDate.plusDays(1), null);

        assertThat(entries).hasSize(3);

        GetAvailabilityDTO dayRead = findKind(entries, AvailabilityKind.DAY);
        assertThat(dayRead.getStatus()).isEqualTo(AvailabilityStatus.FREE);
        assertThat(dayRead.getDate()).isEqualTo(day);
        assertThat(dayRead.getDayOfWeek()).isNull();
        assertThat(dayRead.getStartTime()).isNull();
        assertThat(dayRead.getEndTime()).isNull();

        GetAvailabilityDTO blockRead = findKind(entries, AvailabilityKind.BLOCK);
        assertThat(blockRead.getStatus()).isEqualTo(AvailabilityStatus.BUSY);
        assertThat(blockRead.getDate()).isEqualTo(blockDate);
        assertThat(blockRead.getStartTime()).isEqualTo(LocalTime.of(9, 0));
        assertThat(blockRead.getEndTime()).isEqualTo(LocalTime.of(12, 0));

        GetAvailabilityDTO weeklyRead = findKind(entries, AvailabilityKind.WEEKLY);
        assertThat(weeklyRead.getStatus()).isEqualTo(AvailabilityStatus.FREE);
        assertThat(weeklyRead.getDate()).isNull();
        assertThat(weeklyRead.getDayOfWeek()).isEqualTo(3);
        assertThat(weeklyRead.getStartTime()).isNull();
        assertThat(weeklyRead.getEndTime()).isNull();

        assertThat(blockEntry.getId()).isEqualTo(blockRead.getId());
        assertThat(weeklyEntry.getId()).isEqualTo(weeklyRead.getId());
    }

    @Test
    void omittedStatusDefaultsToFree() {
        GroupFixture group = createGroupWithMember("Alice");
        LocalDate day = LocalDate.now().plusDays(5);

        SaveAvailabilityDTO dto = new SaveAvailabilityDTO();
        dto.setKind(AvailabilityKind.DAY);
        dto.setDate(day);

        GetAvailabilityDTO created = availabilityService.create(
                group.groupId(), group.memberId(), dto, actor(group));

        assertThat(created.getStatus()).isEqualTo(AvailabilityStatus.FREE);
    }

    @Test
    void listsEveryMembersEntriesWithDisplayNames() {
        GroupFixture group = createGroupWithMember("Alice");
        String bobName = "Bob-" + newSuffix();
        int bobId = addMember(group.groupId(), bobName);
        LocalDate day = LocalDate.now().plusDays(7);

        availabilityService.create(
                group.groupId(), group.memberId(), dayDto(day, AvailabilityStatus.FREE), actor(group));
        availabilityService.create(
                group.groupId(), bobId, weeklyDto(1, LocalTime.of(18, 0), LocalTime.of(20, 0), AvailabilityStatus.BUSY),
                new ActingMember(bobId, bobName, "Europe/London"));

        List<GetAvailabilityDTO> entries = availabilityService.list(
                group.groupId(), day.minusDays(1), day.plusDays(1), null);

        assertThat(entries).hasSize(2);
        assertThat(entries).extracting(GetAvailabilityDTO::getDisplayName)
                .containsExactlyInAnyOrder(group.memberName(), bobName);
        GetAvailabilityDTO bobEntry = entries.stream()
                .filter(e -> e.getMemberId() == bobId)
                .findFirst()
                .orElseThrow();
        assertThat(bobEntry.getDisplayName()).isEqualTo(bobName);
        assertThat(bobEntry.getKind()).isEqualTo(AvailabilityKind.WEEKLY);
    }

    @Test
    void createUpdateAndDeleteEachRecordHistoryWithTheActor() {
        GroupFixture group = createGroupWithMember("Alice");
        LocalDate day = LocalDate.now().plusDays(3);

        GetAvailabilityDTO created = availabilityService.create(
                group.groupId(), group.memberId(), dayDto(day, AvailabilityStatus.FREE), actor(group));

        availabilityService.update(
                group.groupId(), group.memberId(), created.getId(), dayDto(day, AvailabilityStatus.BUSY),
                actor(group));

        availabilityService.delete(group.groupId(), group.memberId(), created.getId(), actor(group));

        List<Map<String, Object>> history = historyEntries(group.groupId());
        assertThat(history).hasSize(3);
        assertThat(history.get(0).get("action")).isEqualTo("AVAILABILITY_ADDED");
        assertThat(history.get(0).get("actor_name")).isEqualTo(group.memberName());
        assertThat(history.get(0).get("details"))
                .isEqualTo("Marked " + group.memberName() + " free on " + day);
        assertThat(history.get(1).get("action")).isEqualTo("AVAILABILITY_UPDATED");
        assertThat(history.get(2).get("action")).isEqualTo("AVAILABILITY_REMOVED");

        assertThat(availabilityCount(group.groupId(), group.memberId())).isZero();
    }

    @Test
    void failedValidationLeavesNoEntryOrHistory() {
        GroupFixture group = createGroupWithMember("Alice");
        LocalDate day = LocalDate.now().plusDays(4);

        assertThatThrownBy(() -> availabilityService.create(
                group.groupId(), group.memberId(),
                blockDto(day, LocalTime.of(12, 0), LocalTime.of(11, 0), AvailabilityStatus.FREE),
                actor(group)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode().value()).isEqualTo(400));

        assertThat(availabilityCount(group.groupId(), group.memberId())).isZero();
        assertThat(historyCount(group.groupId())).isZero();
    }

    @Test
    void failingHistoryWriteRollsBackTheAvailabilityEntry() {
        GroupFixture groupA = createGroupWithMember("Alice");
        GroupFixture groupB = createGroupWithMember("Bob");
        LocalDate day = LocalDate.now().plusDays(6);

        assertThatThrownBy(() -> availabilityService.create(
                groupA.groupId(), groupA.memberId(), dayDto(day, AvailabilityStatus.FREE),
                new ActingMember(groupB.memberId(), groupB.memberName(), "Europe/London")))
                .isInstanceOf(ResponseStatusException.class);

        assertThat(availabilityCount(groupA.groupId(), groupA.memberId())).isZero();
        assertThat(historyCount(groupA.groupId())).isZero();
    }

    @Test
    void rejectsMalformedShapesAndCrossGroupTargets() {
        GroupFixture group = createGroupWithMember("Alice");
        GroupFixture otherGroup = createGroupWithMember("Bob");
        LocalDate day = LocalDate.now().plusDays(2);

        assertStatus(() -> availabilityService.create(
                group.groupId(), group.memberId(),
                blockDto(day, LocalTime.of(9, 0), LocalTime.of(9, 0), AvailabilityStatus.FREE), actor(group)),
                400);
        assertStatus(() -> availabilityService.create(
                group.groupId(), group.memberId(), dayWithTimesDto(day), actor(group)),
                400);
        assertStatus(() -> availabilityService.create(
                group.groupId(), group.memberId(), weeklyDtoWithDate(day), actor(group)),
                400);
        assertStatus(() -> availabilityService.create(
                group.groupId(), group.memberId(), weeklyDto(2, LocalTime.of(9, 0), null, AvailabilityStatus.FREE),
                actor(group)),
                400);

        assertStatus(() -> availabilityService.create(
                group.groupId(), otherGroup.memberId(), dayDto(day, AvailabilityStatus.FREE), actor(group)),
                404);
    }

    @Test
    void rejectsUpdatingOrDeletingAnotherMembersEntry() {
        GroupFixture group = createGroupWithMember("Alice");
        GroupFixture otherGroup = createGroupWithMember("Bob");
        String bobName = "Bob-" + newSuffix();
        int bobId = addMember(group.groupId(), bobName);
        LocalDate day = LocalDate.now().plusDays(9);

        GetAvailabilityDTO aliceEntry = availabilityService.create(
                group.groupId(), group.memberId(), dayDto(day, AvailabilityStatus.FREE), actor(group));
        int otherGroupEntryId = availabilityService.create(
                otherGroup.groupId(), otherGroup.memberId(), dayDto(day, AvailabilityStatus.FREE),
                actor(otherGroup)).getId();

        assertStatus(() -> availabilityService.update(
                group.groupId(), bobId, aliceEntry.getId(), dayDto(day, AvailabilityStatus.BUSY),
                new ActingMember(bobId, bobName, "Europe/London")),
                404);
        assertStatus(() -> availabilityService.delete(
                group.groupId(), bobId, aliceEntry.getId(), new ActingMember(bobId, bobName, "Europe/London")),
                404);
        assertStatus(() -> availabilityService.update(
                group.groupId(), group.memberId(), otherGroupEntryId, dayDto(day, AvailabilityStatus.BUSY),
                actor(group)),
                404);
        assertStatus(() -> availabilityService.delete(
                group.groupId(), group.memberId(), otherGroupEntryId, actor(group)),
                404);
        assertStatus(() -> availabilityService.delete(
                group.groupId(), group.memberId(), aliceEntry.getId() + 1_000_000, actor(group)),
                404);

        assertThat(availabilityCount(group.groupId(), group.memberId())).isEqualTo(1);
        assertThat(availabilityCount(otherGroup.groupId(), otherGroup.memberId())).isEqualTo(1);
    }

    @Test
    void rejectsDuplicateWholeDayEntry() {
        GroupFixture group = createGroupWithMember("Alice");
        LocalDate day = LocalDate.now().plusDays(8);

        availabilityService.create(group.groupId(), group.memberId(), dayDto(day, AvailabilityStatus.FREE), actor(group));

        assertStatus(() -> availabilityService.create(
                group.groupId(), group.memberId(), dayDto(day, AvailabilityStatus.BUSY), actor(group)),
                409);
    }

    @Test
    void rejectsTheEntryAfterFiveHundred() {
        GroupFixture group = createGroupWithMember("Alice");
        LocalDate firstDay = LocalDate.now().minusDays(250);

        namedParameterJdbcTemplate.update("""
                        INSERT INTO member_availability (group_id, member_id, kind, status, on_date)
                        SELECT :groupId, :memberId, 'DAY', 'FREE', (:firstDay)::date + g
                        FROM generate_series(0, 499) AS g
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", group.groupId())
                        .addValue("memberId", group.memberId())
                        .addValue("firstDay", java.sql.Date.valueOf(firstDay)));

        assertThat(availabilityCount(group.groupId(), group.memberId())).isEqualTo(500);

        assertStatus(() -> availabilityService.create(
                group.groupId(), group.memberId(), dayDto(LocalDate.now().plusDays(400), AvailabilityStatus.FREE),
                actor(group)),
                400);
    }

    @Test
    void databaseConstraintsRejectAnInvalidKindShape() {
        GroupFixture group = createGroupWithMember("Alice");

        assertThatThrownBy(() -> namedParameterJdbcTemplate.update("""
                        INSERT INTO member_availability
                            (group_id, member_id, kind, status, on_date, start_time, end_time)
                        VALUES
                            (:groupId, :memberId, 'DAY', 'FREE', :day, :startTime, :endTime)
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", group.groupId())
                        .addValue("memberId", group.memberId())
                        .addValue("day", java.sql.Date.valueOf(LocalDate.now().plusDays(1)))
                        .addValue("startTime", java.sql.Time.valueOf(LocalTime.of(9, 0)))
                        .addValue("endTime", java.sql.Time.valueOf(LocalTime.of(10, 0)))))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private SaveAvailabilityDTO dayDto(LocalDate day, AvailabilityStatus status) {
        SaveAvailabilityDTO dto = new SaveAvailabilityDTO();
        dto.setKind(AvailabilityKind.DAY);
        dto.setStatus(status);
        dto.setDate(day);
        return dto;
    }

    private SaveAvailabilityDTO dayWithTimesDto(LocalDate day) {
        SaveAvailabilityDTO dto = dayDto(day, AvailabilityStatus.FREE);
        dto.setStartTime(LocalTime.of(9, 0));
        dto.setEndTime(LocalTime.of(10, 0));
        return dto;
    }

    private SaveAvailabilityDTO blockDto(LocalDate day,
                                         LocalTime start,
                                         LocalTime end,
                                         AvailabilityStatus status) {
        SaveAvailabilityDTO dto = new SaveAvailabilityDTO();
        dto.setKind(AvailabilityKind.BLOCK);
        dto.setStatus(status);
        dto.setDate(day);
        dto.setStartTime(start);
        dto.setEndTime(end);
        return dto;
    }

    private SaveAvailabilityDTO weeklyDto(Integer dayOfWeek,
                                          LocalTime start,
                                          LocalTime end,
                                          AvailabilityStatus status) {
        SaveAvailabilityDTO dto = new SaveAvailabilityDTO();
        dto.setKind(AvailabilityKind.WEEKLY);
        dto.setStatus(status);
        dto.setDayOfWeek(dayOfWeek);
        dto.setStartTime(start);
        dto.setEndTime(end);
        return dto;
    }

    private SaveAvailabilityDTO weeklyDtoWithDate(LocalDate day) {
        SaveAvailabilityDTO dto = weeklyDto(1, null, null, AvailabilityStatus.FREE);
        dto.setDate(day);
        return dto;
    }

    private GetAvailabilityDTO findKind(List<GetAvailabilityDTO> entries, AvailabilityKind kind) {
        return entries.stream()
                .filter(e -> e.getKind() == kind)
                .findFirst()
                .orElseThrow();
    }

    private ActingMember actor(GroupFixture group) {
        return new ActingMember(group.memberId(), group.memberName(), "Europe/London");
    }

    private void assertStatus(ThrowingCall call, int expectedStatus) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode().value()).isEqualTo(expectedStatus));
    }

    private int availabilityCount(int groupId, int memberId) {
        Integer count = namedParameterJdbcTemplate.queryForObject("""
                        SELECT count(*)
                        FROM member_availability
                        WHERE group_id = :groupId
                          AND member_id = :memberId
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", groupId)
                        .addValue("memberId", memberId),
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

    private List<Map<String, Object>> historyEntries(int groupId) {
        return namedParameterJdbcTemplate.queryForList("""
                        SELECT actor_name, action, details
                        FROM group_history
                        WHERE group_id = :groupId
                        ORDER BY id ASC
                        """,
                new MapSqlParameterSource("groupId", groupId));
    }

    private GroupFixture createGroupWithMember(String memberName) {
        String suffix = newSuffix();
        String groupName = "CON24-" + suffix;
        String uniqueMemberName = memberName + "-" + suffix;

        Integer groupId = namedParameterJdbcTemplate.queryForObject("""
                        INSERT INTO groups (name, password_hash, admin_passphrase_hash)
                        VALUES (:name, :passwordHash, :adminPassphraseHash)
                        RETURNING id
                        """,
                new MapSqlParameterSource()
                        .addValue("name", groupName)
                        .addValue("passwordHash", "$2a$10$test-only-group-password-hash")
                        .addValue("adminPassphraseHash", "$2a$10$test-only-admin-passphrase-hash"),
                Integer.class);
        assertThat(groupId).isNotNull();
        createdGroupIds.add(groupId);

        int memberId = addMember(groupId, uniqueMemberName);
        return new GroupFixture(groupId, groupName, memberId, uniqueMemberName);
    }

    private int addMember(int groupId, String displayName) {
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

    private String newSuffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toLowerCase(Locale.ROOT);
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

    @FunctionalInterface
    private interface ThrowingCall {
        void run();
    }

    private record GroupFixture(int groupId, String groupName, int memberId, String memberName) {
    }
}

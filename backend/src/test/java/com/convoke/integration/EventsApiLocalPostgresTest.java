package com.convoke.integration;

import com.convoke.security.JwtService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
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
class EventsApiLocalPostgresTest {

    private static final String TEST_SCHEMA = "public";
    private static final String DATABASE_NAME = databaseNameFromUrl(System.getenv("CONVOKE_TEST_DB_URL"));
    private static final String JWT_SECRET = "Y29udm9rZS10ZXN0LW9ubHktand0LXNlY3JldC0zMmI=";

    @Autowired
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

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
        MapSqlParameterSource params = new MapSqlParameterSource("ids", createdGroupIds);
        namedParameterJdbcTemplate.update("DELETE FROM events WHERE group_id IN (:ids)", params);
        namedParameterJdbcTemplate.update("DELETE FROM groups WHERE id IN (:ids)", params);
        createdGroupIds.clear();
    }

    @Test
    void createsAndReadsAnEventWithCreatorName() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());

        MvcResult created = mockMvc.perform(post("/api/groups/{name}/events", group.groupName())
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", String.valueOf(bob.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night\",\"description\":\"Bring snacks\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Games night"))
                .andExpect(jsonPath("$.description").value("Bring snacks"))
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.createdById").value(bob.id()))
                .andExpect(jsonPath("$.createdByName").value(bob.name()))
                .andReturn();

        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(eventId))
                .andExpect(jsonPath("$.title").value("Games night"))
                .andExpect(jsonPath("$.description").value("Bring snacks"))
                .andExpect(jsonPath("$.createdByName").value(bob.name()));
    }

    @Test
    void createsEventWithLocationAndTimedStartEnd() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        String token = tokenFor(group.groupId(), group.groupName());

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"location\":\"  The Blue Door  \",\"allDay\":false,"
                        + "\"dates\":[\"" + dateInDays(5) + "\"],"
                        + "\"startTime\":\"19:30\",\"endTime\":\"22:00\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.location").value("The Blue Door"))
                .andExpect(jsonPath("$.allDay").value(false))
                .andExpect(jsonPath("$.startTime").value("19:30:00"))
                .andExpect(jsonPath("$.endTime").value("22:00:00"))
                .andReturn();

        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.location").value("The Blue Door"))
                .andExpect(jsonPath("$.allDay").value(false))
                .andExpect(jsonPath("$.startTime").value("19:30:00"))
                .andExpect(jsonPath("$.endTime").value("22:00:00"));
    }

    @Test
    void timedEventStoresAndReturnsCreatorTimeZoneWhileAllDayStoresNull() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        setMemberTimeZone(group.groupId(), alice.id(), "Asia/Tokyo");
        setMemberTimeZone(group.groupId(), bob.id(), "America/New_York");
        String token = tokenFor(group.groupId(), group.groupName());

        MvcResult timed = postEvent(group, alice, "{\"title\":\"Tokyo call\","
                        + "\"allDay\":false,\"dates\":[\"" + dateInDays(5) + "\"],"
                        + "\"startTime\":\"19:30\",\"endTime\":\"22:00\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.timeZone").value("Asia/Tokyo"))
                .andReturn();
        int timedId = JsonPath.read(timed.getResponse().getContentAsString(), "$.id");
        assertThat(eventTimeZone(timedId)).isEqualTo("Asia/Tokyo");

        MvcResult allDay = postEvent(group, bob, "{\"title\":\"NY picnic\","
                        + "\"allDay\":true,\"dates\":[\"" + dateInDays(5) + "\"]}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.timeZone").value(nullValue()))
                .andReturn();
        int allDayId = JsonPath.read(allDay.getResponse().getContentAsString(), "$.id");
        assertThat(eventTimeZone(allDayId)).isNull();

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), timedId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timeZone").value("Asia/Tokyo"));
    }

    @Test
    void editingKeepsExistingEventTimeZoneAndUsesEditorZoneWhenNoneExists() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        setMemberTimeZone(group.groupId(), alice.id(), "Asia/Tokyo");
        setMemberTimeZone(group.groupId(), bob.id(), "America/New_York");
        String token = tokenFor(group.groupId(), group.groupName());

        MvcResult timed = postEvent(group, alice, "{\"title\":\"Tokyo call\","
                        + "\"allDay\":false,\"dates\":[\"" + dateInDays(5) + "\"],"
                        + "\"startTime\":\"19:30\",\"endTime\":\"22:00\"}")
                .andReturn();
        int timedId = JsonPath.read(timed.getResponse().getContentAsString(), "$.id");

        putEvent(group, bob, timedId, "{\"title\":\"Tokyo call\",\"allDay\":false,"
                        + "\"startTime\":\"20:00\",\"endTime\":\"22:00\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timeZone").value("Asia/Tokyo"));
        assertThat(eventTimeZone(timedId)).isEqualTo("Asia/Tokyo");

        MvcResult allDay = postEvent(group, alice, "{\"title\":\"All day\","
                        + "\"allDay\":true,\"dates\":[\"" + dateInDays(6) + "\"]}")
                .andReturn();
        int allDayId = JsonPath.read(allDay.getResponse().getContentAsString(), "$.id");
        assertThat(eventTimeZone(allDayId)).isNull();

        putEvent(group, bob, allDayId, "{\"title\":\"Now timed\",\"allDay\":false,"
                        + "\"startTime\":\"09:00\",\"endTime\":\"10:00\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timeZone").value("America/New_York"));
        assertThat(eventTimeZone(allDayId)).isEqualTo("America/New_York");
    }

    @Test
    void databaseEnforcesEventTimeZoneShape() {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);

        assertThatThrownBy(() -> namedParameterJdbcTemplate.update("""
                        INSERT INTO events (group_id, created_by, title, status, all_day, start_time)
                        VALUES (:groupId, :createdBy, 'Timed without zone', 'PROPOSED', false, '19:00')
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", group.groupId())
                        .addValue("createdBy", alice.id())))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> namedParameterJdbcTemplate.update("""
                        INSERT INTO events (group_id, created_by, title, status, all_day, time_zone)
                        VALUES (:groupId, :createdBy, 'All-day with zone', 'PROPOSED', true, 'UTC')
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", group.groupId())
                        .addValue("createdBy", alice.id())))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void createsAllDayEventWithLocation() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);

        postEvent(group, alice, "{\"title\":\"Picnic\",\"location\":\"The park\",\"allDay\":true}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.location").value("The park"))
                .andExpect(jsonPath("$.allDay").value(true))
                .andExpect(jsonPath("$.startTime").value(nullValue()))
                .andExpect(jsonPath("$.endTime").value(nullValue()));
    }

    @Test
    void eventWithOnlyATitleDefaultsToAllDayWithoutLocation() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        String token = tokenFor(group.groupId(), group.groupName());

        mockMvc.perform(post("/api/groups/{name}/events", group.groupName())
                        .header("Authorization", "Bearer " + token)
                        .header("X-Convoke-Member", String.valueOf(alice.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"  Games night  \"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Games night"))
                .andExpect(jsonPath("$.description").value(nullValue()))
                .andExpect(jsonPath("$.location").value(nullValue()))
                .andExpect(jsonPath("$.allDay").value(true))
                .andExpect(jsonPath("$.startTime").value(nullValue()))
                .andExpect(jsonPath("$.endTime").value(nullValue()));
    }

    @Test
    void acceptsStartTimeWithoutEndTime() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        String token = tokenFor(group.groupId(), group.groupName());

        MvcResult created = postEvent(group, alice, "{\"title\":\"Doors open\","
                        + "\"allDay\":false,\"dates\":[\"" + dateInDays(5) + "\"],"
                        + "\"startTime\":\"19:00\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.allDay").value(false))
                .andExpect(jsonPath("$.startTime").value("19:00:00"))
                .andExpect(jsonPath("$.endTime").value(nullValue()))
                .andReturn();

        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.startTime").value("19:00:00"))
                .andExpect(jsonPath("$.endTime").value(nullValue()));
    }

    @Test
    void rejectsInvalidTimeCombinations() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);

        postEvent(group, alice, "{\"title\":\"All day with times\",\"dates\":[\""
                        + dateInDays(5) + "\"],"
                + "\"allDay\":true,\"startTime\":\"10:00\"}")
                .andExpect(status().isBadRequest());
        postEvent(group, alice, "{\"title\":\"Timed without start\",\"allDay\":false,"
                + "\"dates\":[\"" + dateInDays(5) + "\"]}")
                .andExpect(status().isBadRequest());
        postEvent(group, alice, "{\"title\":\"End before start\",\"allDay\":false,"
                + "\"dates\":[\"" + dateInDays(5) + "\"],"
                + "\"startTime\":\"20:00\",\"endTime\":\"19:00\"}")
                .andExpect(status().isBadRequest());
        postEvent(group, alice, "{\"title\":\"End equals start\",\"allDay\":false,"
                + "\"dates\":[\"" + dateInDays(5) + "\"],"
                + "\"startTime\":\"20:00\",\"endTime\":\"20:00\"}")
                .andExpect(status().isBadRequest());

        assertThat(eventCount(group.groupId())).isZero();
    }

    @Test
    void listsAllEventsNewestFirstWithoutActingMemberHeader() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        String token = tokenFor(group.groupId(), group.groupName());

        createEvent(group, alice, "First");
        createEvent(group, alice, "Second");
        createEvent(group, alice, "Third");

        mockMvc.perform(get("/api/groups/{name}/events", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[*].title", contains("Third", "Second", "First")));
    }

    @Test
    void listReturnsLocationAndTimes() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        String token = tokenFor(group.groupId(), group.groupName());

        createEventFromJson(group, alice, "{\"title\":\"Games night\",\"location\":\"The Blue Door\","
                + "\"allDay\":false,\"dates\":[\"" + dateInDays(5) + "\"],"
                + "\"startTime\":\"18:00\",\"endTime\":\"20:00\"}");
        createEventFromJson(group, alice, "{\"title\":\"All day picnic\",\"location\":\"The park\"}");

        mockMvc.perform(get("/api/groups/{name}/events", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].title").value("All day picnic"))
                .andExpect(jsonPath("$[0].location").value("The park"))
                .andExpect(jsonPath("$[0].allDay").value(true))
                .andExpect(jsonPath("$[0].startTime").value(nullValue()))
                .andExpect(jsonPath("$[0].endTime").value(nullValue()))
                .andExpect(jsonPath("$[1].title").value("Games night"))
                .andExpect(jsonPath("$[1].location").value("The Blue Door"))
                .andExpect(jsonPath("$[1].allDay").value(false))
                .andExpect(jsonPath("$[1].startTime").value("18:00:00"))
                .andExpect(jsonPath("$[1].endTime").value("20:00:00"));
    }

    @Test
    void eventsAreIsolatedBetweenGroups() throws Exception {
        GroupFixture groupA = createGroup("Alice");
        GroupFixture groupB = createGroup("Bob");
        Member alice = groupA.members().get(0);
        Member bob = groupB.members().get(0);
        String tokenA = tokenFor(groupA.groupId(), groupA.groupName());

        int eventInB = createEvent(groupB, bob, "Secret party");

        mockMvc.perform(get("/api/groups/{name}/events", groupA.groupName())
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", groupA.groupName(), eventInB)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Event not found"));
    }

    @Test
    void nameMismatchReturnsNotFoundAndCreatesNothing() throws Exception {
        GroupFixture groupA = createGroup("Alice");
        GroupFixture groupB = createGroup("Bob");
        Member alice = groupA.members().get(0);
        String tokenA = tokenFor(groupA.groupId(), groupA.groupName());

        int eventInA = createEvent(groupA, alice, "Games night");

        mockMvc.perform(get("/api/groups/{name}/events", groupB.groupName())
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"));

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", groupB.groupName(), eventInA)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"));

        mockMvc.perform(post("/api/groups/{name}/events", groupB.groupName())
                        .header("Authorization", "Bearer " + tokenA)
                        .header("X-Convoke-Member", String.valueOf(alice.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Sneaky event\"}"))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"));

        assertThat(eventCount(groupA.groupId())).isEqualTo(1);
        assertThat(eventCount(groupB.groupId())).isZero();
    }

    @Test
    void createRequiresAnActingMemberFromTheSameGroup() throws Exception {
        GroupFixture groupA = createGroup("Alice");
        GroupFixture groupB = createGroup("Bob");
        Member bob = groupB.members().get(0);
        String tokenA = tokenFor(groupA.groupId(), groupA.groupName());

        mockMvc.perform(post("/api/groups/{name}/events", groupA.groupName())
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Acting member is required"));

        mockMvc.perform(post("/api/groups/{name}/events", groupA.groupName())
                        .header("Authorization", "Bearer " + tokenA)
                        .header("X-Convoke-Member", String.valueOf(bob.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Games night\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Invalid acting member"));

        assertThat(eventCount(groupA.groupId())).isZero();
    }

    @Test
    void rejectsBlankOrOverlongFields() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        String token = tokenFor(group.groupId(), group.groupName());

        postEvent(group, alice, "{\"title\":\"   \"}")
                .andExpect(status().isBadRequest());
        postEvent(group, alice, "{\"title\":\"" + "A".repeat(201) + "\"}")
                .andExpect(status().isBadRequest());
        postEvent(group, alice, "{\"title\":\"Games night\",\"description\":\""
                + "D".repeat(2001) + "\"}")
                .andExpect(status().isBadRequest());
        postEvent(group, alice, "{\"title\":\"Games night\",\"location\":\""
                + "L".repeat(201) + "\"}")
                .andExpect(status().isBadRequest());

        assertThat(eventCount(group.groupId())).isZero();

        postEvent(group, alice, "{\"title\":\"Games night\",\"location\":\"   \"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.location").value(nullValue()));
    }

    @Test
    void createsEventWithVotingConfigAndDefaults() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        String token = tokenFor(group.groupId(), group.groupName());
        String cutoff = futureCutoff();

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\"}}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.votingConfig.votingCutoff").value(cutoff))
                .andExpect(jsonPath("$.votingConfig.responseOptions", contains("Yes", "No")))
                .andExpect(jsonPath("$.votingConfig.resolutionMode").value("AUTOMATIC"))
                .andExpect(jsonPath("$.votingConfig.membersCanAddDates").value(true))
                .andReturn();

        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votingConfig.votingCutoff").value(cutoff))
                .andExpect(jsonPath("$.votingConfig.responseOptions", contains("Yes", "No")))
                .andExpect(jsonPath("$.votingConfig.resolutionMode").value("AUTOMATIC"))
                .andExpect(jsonPath("$.votingConfig.membersCanAddDates").value(true));
    }

    @Test
    void createsEventWithCustomVotingConfig() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        String token = tokenFor(group.groupId(), group.groupName());
        String cutoff = futureCutoff();

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"responseOptions\":[\" Yes \",\"Maybe\",\" No \"],"
                        + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":false}}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.votingConfig.votingCutoff").value(cutoff))
                .andExpect(jsonPath("$.votingConfig.responseOptions", contains("Yes", "Maybe", "No")))
                .andExpect(jsonPath("$.votingConfig.resolutionMode").value("MANUAL"))
                .andExpect(jsonPath("$.votingConfig.membersCanAddDates").value(false))
                .andReturn();

        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votingConfig.votingCutoff").value(cutoff))
                .andExpect(jsonPath("$.votingConfig.responseOptions", contains("Yes", "Maybe", "No")))
                .andExpect(jsonPath("$.votingConfig.resolutionMode").value("MANUAL"))
                .andExpect(jsonPath("$.votingConfig.membersCanAddDates").value(false));

        mockMvc.perform(get("/api/groups/{name}/events", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].votingConfig.votingCutoff").value(cutoff))
                .andExpect(jsonPath("$[0].votingConfig.responseOptions", contains("Yes", "Maybe", "No")))
                .andExpect(jsonPath("$[0].votingConfig.resolutionMode").value("MANUAL"))
                .andExpect(jsonPath("$[0].votingConfig.membersCanAddDates").value(false));
    }

    @Test
    void votingConfigWithoutCutoffIsRejected() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);

        postEvent(group, alice, "{\"title\":\"Games night\",\"dates\":[\""
                        + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{}}")
                .andExpect(status().isBadRequest());
        postEvent(group, alice, "{\"title\":\"Games night\",\"dates\":[\""
                        + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{"
                        + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":false}}")
                .andExpect(status().isBadRequest());

        assertThat(eventCount(group.groupId())).isZero();
        assertThat(voteOptionCount(group.groupId())).isZero();
    }

    @Test
    void pastOrPresentCutoffIsRejected() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        String past = Instant.now().minus(1, ChronoUnit.HOURS)
                .truncatedTo(ChronoUnit.SECONDS).toString();
        String present = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();

        postEvent(group, alice, "{\"title\":\"Past cutoff\",\"dates\":[\""
                        + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{"
                        + "\"votingCutoff\":\"" + past + "\"}}")
                .andExpect(status().isBadRequest());
        postEvent(group, alice, "{\"title\":\"Present cutoff\",\"dates\":[\""
                        + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{"
                        + "\"votingCutoff\":\"" + present + "\"}}")
                .andExpect(status().isBadRequest());

        assertThat(eventCount(group.groupId())).isZero();
        assertThat(voteOptionCount(group.groupId())).isZero();
    }

    @Test
    void eventWithoutVotingConfigHasNullVotingConfig() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        String token = tokenFor(group.groupId(), group.groupName());

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.votingConfig").value(nullValue()))
                .andReturn();

        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votingConfig").value(nullValue()));

        mockMvc.perform(get("/api/groups/{name}/events", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].votingConfig").value(nullValue()));
    }

    @ParameterizedTest
    @MethodSource("invalidResponseOptions")
    void rejectsInvalidResponseOptions(String responseOptionsJson) throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);

        postEvent(group, alice, "{\"title\":\"Games night\",\"dates\":[\""
                        + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{"
                        + "\"votingCutoff\":\"" + futureCutoff() + "\","
                        + "\"responseOptions\":" + responseOptionsJson + "}}")
                .andExpect(status().isBadRequest());

        assertThat(eventCount(group.groupId())).isZero();
        assertThat(voteOptionCount(group.groupId())).isZero();
    }

    @Test
    void rejectsUnknownResolutionMode() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);

        postEvent(group, alice, "{\"title\":\"Games night\",\"dates\":[\""
                        + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{"
                        + "\"votingCutoff\":\"" + futureCutoff() + "\","
                        + "\"resolutionMode\":\"MAJORITY\"}}")
                .andExpect(status().isBadRequest());

        assertThat(eventCount(group.groupId())).isZero();
        assertThat(voteOptionCount(group.groupId())).isZero();
    }

    @Test
    void votingConfigIsIsolatedBetweenGroups() throws Exception {
        GroupFixture groupA = createGroup("Alice");
        GroupFixture groupB = createGroup("Bob");
        Member bob = groupB.members().get(0);
        String tokenA = tokenFor(groupA.groupId(), groupA.groupName());

        int eventInB = createEventFromJson(groupB, bob, "{\"title\":\"Secret party\","
                + "\"dates\":[\"" + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\"}}");

        mockMvc.perform(get("/api/groups/{name}/events", groupA.groupName())
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", groupA.groupName(), eventInB)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Event not found"));
    }

    @Test
    void creatingAnEventRecordsHistoryForTheActingMember() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());

        createEventFromJson(group, bob, "{\"title\":\"Games night\",\"dates\":[\""
                + dateInDays(5) + "\"]}");

        mockMvc.perform(get("/api/groups/{name}/history", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.action=='EVENT_CREATED')]", hasSize(1)))
                .andExpect(jsonPath("$[?(@.action=='EVENT_CREATED')].actorName",
                        contains(bob.name())))
                .andExpect(jsonPath("$[?(@.action=='EVENT_CREATED')].details",
                        contains("Games night")))
                .andExpect(jsonPath("$[?(@.action=='EVENT_DATE_CONFIRMED')]", hasSize(1)))
                .andExpect(jsonPath("$[?(@.action=='EVENT_DATE_CONFIRMED')].actorName",
                        contains(bob.name())));
    }


    @Test
    void createsSingleDateEventAsConfirmedWithoutVotingConfig() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        String token = tokenFor(group.groupId(), group.groupName());
        String date = dateInDays(10);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"allDay\":false,\"dates\":[\"" + date + "\"],"
                        + "\"startTime\":\"19:30\",\"endTime\":\"22:00\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.votingConfig").value(nullValue()))
                .andExpect(jsonPath("$.defaultDateId").value(nullValue()))
                .andExpect(jsonPath("$.confirmedDateId").isNumber())
                .andExpect(jsonPath("$.confirmedAt").value(notNullValue()))
                .andExpect(jsonPath("$.resolutionMethod").value("SINGLE_DATE"))
                .andExpect(jsonPath("$.dates", hasSize(1)))
                .andExpect(jsonPath("$.dates[0].date").value(date))
                .andExpect(jsonPath("$.dates[0].addedByName").value(alice.name()))
                .andExpect(jsonPath("$.dates[0].votes", hasSize(0)))
                .andReturn();

        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int confirmedDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.confirmedDateId");

        assertThat(voteOptionCount(group.groupId())).isZero();
        assertThat(dateConfirmation(group.groupId(), eventId)).isEqualTo(confirmedDateId);

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(confirmedDateId))
                .andExpect(jsonPath("$.resolutionMethod").value("SINGLE_DATE"))
                .andExpect(jsonPath("$.confirmedAt").value(notNullValue()))
                .andExpect(jsonPath("$.dates[0].date").value(date));

        mockMvc.perform(get("/api/groups/{name}/history", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.action=='EVENT_DATE_CONFIRMED')]", hasSize(1)))
                .andExpect(jsonPath("$[?(@.action=='EVENT_DATE_CONFIRMED')].actorName",
                        contains(alice.name())))
                .andExpect(jsonPath("$[?(@.action=='EVENT_DATE_CONFIRMED')].details",
                        contains(date + " (SINGLE_DATE)")));
    }

    @Test
    void proposerConfirmsManualEventAndEndsVoting() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());
        String first = dateInDays(5);
        String second = dateInDays(6);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\","
                        + "\"resolutionMode\":\"MANUAL\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int firstDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[0].id");
        int yes = optionId(eventId, "Yes");

        putVote(group, bob, eventId, firstDateId, "{\"optionId\":" + yes + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROPOSED"));

        postConfirm(group, alice, eventId, firstDateId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(firstDateId))
                .andExpect(jsonPath("$.confirmedAt").value(notNullValue()))
                .andExpect(jsonPath("$.resolutionMethod").value("MANUAL"));

        postConfirm(group, alice, eventId, firstDateId)
                .andExpect(status().isConflict())
                .andExpect(content().string("Event is already confirmed"));

        putVote(group, bob, eventId, firstDateId, "{\"optionId\":" + yes + "}")
                .andExpect(status().isConflict())
                .andExpect(content().string("Voting is not open for this event"));
        postDate(group, bob, eventId, "{\"date\":\"" + dateInDays(7) + "\"}")
                .andExpect(status().isConflict())
                .andExpect(content().string("Voting is not open for this event"));

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(firstDateId))
                .andExpect(jsonPath("$.resolutionMethod").value("MANUAL"));

        mockMvc.perform(get("/api/groups/{name}/history", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.action=='EVENT_DATE_CONFIRMED')]", hasSize(1)))
                .andExpect(jsonPath("$[?(@.action=='EVENT_DATE_CONFIRMED')].actorName",
                        contains(alice.name())))
                .andExpect(jsonPath("$[?(@.action=='EVENT_DATE_CONFIRMED')].details",
                        contains(first + " (MANUAL)")));
    }

    @Test
    void confirmRejectsMissingDateNonProposerAutomaticEventAndForeignDate() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String first = dateInDays(5);
        String second = dateInDays(6);

        MvcResult manual = postEvent(group, alice, "{\"title\":\"Manual night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\","
                        + "\"resolutionMode\":\"MANUAL\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int manualEventId = JsonPath.read(manual.getResponse().getContentAsString(), "$.id");
        int manualFirstDateId = JsonPath.read(manual.getResponse().getContentAsString(),
                "$.dates[0].id");

        MvcResult automatic = postEvent(group, alice, "{\"title\":\"Automatic night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int automaticEventId = JsonPath.read(automatic.getResponse().getContentAsString(), "$.id");
        int automaticFirstDateId = JsonPath.read(automatic.getResponse().getContentAsString(),
                "$.dates[0].id");

        postConfirmJson(group, alice, manualEventId, "{}")
                .andExpect(status().isBadRequest())
                .andExpect(content().string("A date is required"));

        postConfirm(group, bob, manualEventId, manualFirstDateId)
                .andExpect(status().isForbidden())
                .andExpect(content().string("Only the proposer can confirm a date"));

        postConfirm(group, alice, automaticEventId, automaticFirstDateId)
                .andExpect(status().isConflict())
                .andExpect(content().string("This event resolves automatically"));

        postConfirm(group, alice, manualEventId, automaticFirstDateId)
                .andExpect(status().isNotFound())
                .andExpect(content().string("Event date not found"));

        postConfirm(group, alice, manualEventId, manualFirstDateId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));
        postConfirm(group, alice, manualEventId, manualFirstDateId)
                .andExpect(status().isConflict())
                .andExpect(content().string("Event is already confirmed"));

        assertThat(historyCount(group.groupId(), "EVENT_DATE_CONFIRMED")).isEqualTo(1);
    }

    @Test
    void manualEventPastCutoffRejectsVotesButProposerCanStillConfirm() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());
        String first = dateInDays(5);
        String second = dateInDays(6);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\","
                        + "\"resolutionMode\":\"MANUAL\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int firstDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[0].id");
        int yes = optionId(eventId, "Yes");

        namedParameterJdbcTemplate.update("""
                        UPDATE events
                        SET voting_cutoff = now() - interval '1 hour'
                        WHERE id = :eventId
                          AND group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("groupId", group.groupId()));

        putVote(group, bob, eventId, firstDateId, "{\"optionId\":" + yes + "}")
                .andExpect(status().isConflict())
                .andExpect(content().string("Voting has closed for this event"));
        postDate(group, bob, eventId, "{\"date\":\"" + dateInDays(7) + "\"}")
                .andExpect(status().isConflict())
                .andExpect(content().string("Voting has closed for this event"));

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.confirmedDateId").value(nullValue()));

        postConfirm(group, alice, eventId, firstDateId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(firstDateId))
                .andExpect(jsonPath("$.confirmedAt").value(notNullValue()))
                .andExpect(jsonPath("$.resolutionMethod").value("MANUAL"));

        assertThat(voteRowsForDate(firstDateId)).isZero();
        assertThat(dateCount(eventId)).isEqualTo(2);
        mockMvc.perform(get("/api/groups/{name}/history", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.action=='EVENT_DATE_CONFIRMED')]", hasSize(1)))
                .andExpect(jsonPath("$[?(@.action=='EVENT_DATE_CONFIRMED')].actorName",
                        contains(alice.name())))
                .andExpect(jsonPath("$[?(@.action=='EVENT_DATE_CONFIRMED')].details",
                        contains(first + " (MANUAL)")));
    }

    @Test
    void rejectsStartAndEndTimesWithoutCandidateDate() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);

        postEvent(group, alice, "{\"title\":\"Timed only\",\"allDay\":false,"
                        + "\"startTime\":\"19:30\",\"endTime\":\"22:00\"}")
                .andExpect(status().isBadRequest());

        assertThat(eventCount(group.groupId())).isZero();
    }

    @Test
    void createsVotingEventWithDatesAndDefaultDateIsEarliestWhenOmitted() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());
        String cutoff = futureCutoff();
        String first = dateInDays(5);
        String second = dateInDays(6);
        String third = dateInDays(7);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + third + "\",\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\"}}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.confirmedDateId").value(nullValue()))
                .andExpect(jsonPath("$.defaultDateId").isNumber())
                .andExpect(jsonPath("$.dates", hasSize(3)))
                .andExpect(jsonPath("$.dates[*].date", contains(first, second, third)))
                .andExpect(jsonPath("$.dates[0].addedByName").value(alice.name()))
                .andReturn();

        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int defaultDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.defaultDateId");
        int firstDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[0].id");

        assertThat(defaultDateId).isEqualTo(firstDateId);
        assertThat(activeDateMemberIds(group.groupId(), eventId))
                .containsExactly(alice.id(), alice.id(), alice.id());

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defaultDateId").value(defaultDateId))
                .andExpect(jsonPath("$.dates", hasSize(3)))
                .andExpect(jsonPath("$.dates[0].date").value(first))
                .andExpect(jsonPath("$.dates[0].votes", hasSize(0)));

        mockMvc.perform(get("/api/groups/{name}/events", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].dates", hasSize(3)))
                .andExpect(jsonPath("$[0].dates[0].date").value(first))
                .andExpect(jsonPath("$[0].defaultDateId").value(defaultDateId));

        assertThat(bob.id()).isNotEqualTo(alice.id());
    }

    @Test
    void storesProposerChosenDefaultDate() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        String first = dateInDays(5);
        String second = dateInDays(8);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"defaultDate\":\"" + second + "\","
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\"}}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.defaultDateId").isNumber())
                .andReturn();

        int defaultDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.defaultDateId");
        int secondDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[1].id");
        assertThat(defaultDateId).isEqualTo(secondDateId);
    }

    @Test
    void acceptsCustomVoteOptionAndCanStoreAVoteForIt() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());
        String first = dateInDays(5);
        String second = dateInDays(6);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\","
                        + "\"responseOptions\":[\"In\",\"Out\"]}}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.votingConfig.responseOptions", contains("In", "Out")))
                .andReturn();

        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int firstDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[0].id");
        Integer optionId = namedParameterJdbcTemplate.queryForObject("""
                        SELECT id
                        FROM event_vote_options
                        WHERE event_id = :eventId
                          AND label = 'In'
                        """,
                new MapSqlParameterSource("eventId", eventId),
                Integer.class);
        assertThat(optionId).isNotNull();

        namedParameterJdbcTemplate.update("""
                        INSERT INTO event_date_votes (event_date_id, member_id, option_id)
                        VALUES (:eventDateId, :memberId, :optionId)
                        """,
                new MapSqlParameterSource()
                        .addValue("eventDateId", firstDateId)
                        .addValue("memberId", bob.id())
                        .addValue("optionId", optionId));

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dates[0].votes", hasSize(1)))
                .andExpect(jsonPath("$.dates[0].votes[0].memberId").value(bob.id()))
                .andExpect(jsonPath("$.dates[0].votes[0].memberName").value(bob.name()))
                .andExpect(jsonPath("$.dates[0].votes[0].optionId").value(optionId));
    }

    @Test
    void rejectsMoreThanOneDateWithoutVotingConfig() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);

        postEvent(group, alice, "{\"title\":\"Games night\",\"dates\":[\""
                        + dateInDays(5) + "\",\"" + dateInDays(6) + "\"]}")
                .andExpect(status().isBadRequest());

        assertThat(eventCount(group.groupId())).isZero();
    }

    @Test
    void rejectsVotingConfigWithZeroOrOneDate() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);

        postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\"}}")
                .andExpect(status().isBadRequest());
        postEvent(group, alice, "{\"title\":\"Games night\",\"dates\":[\""
                        + dateInDays(5) + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\"}}")
                .andExpect(status().isBadRequest());

        assertThat(eventCount(group.groupId())).isZero();
    }


    @Test
    void votesWithEachCustomOptionAndRejectsOptionFromAnotherEvent() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());
        String first = dateInDays(5);
        String second = dateInDays(6);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\","
                        + "\"responseOptions\":[\"In\",\"Out\"]}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int firstDateId = JsonPath.read(created.getResponse().getContentAsString(), "$.dates[0].id");
        int secondDateId = JsonPath.read(created.getResponse().getContentAsString(), "$.dates[1].id");
        int inOption = optionId(eventId, "In");
        int outOption = optionId(eventId, "Out");

        putVote(group, bob, eventId, firstDateId, "{\"optionId\":" + inOption + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dates[0].votes", hasSize(1)))
                .andExpect(jsonPath("$.dates[0].votes[0].memberId").value(bob.id()))
                .andExpect(jsonPath("$.dates[0].votes[0].memberName").value(bob.name()))
                .andExpect(jsonPath("$.dates[0].votes[0].optionId").value(inOption));

        putVote(group, bob, eventId, secondDateId, "{\"optionId\":" + outOption + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dates[0].votes[0].optionId").value(inOption))
                .andExpect(jsonPath("$.dates[1].votes", hasSize(1)))
                .andExpect(jsonPath("$.dates[1].votes[0].optionId").value(outOption));

        MvcResult otherEvent = postEvent(group, alice, "{\"title\":\"Other event\","
                        + "\"dates\":[\"" + dateInDays(7) + "\",\"" + dateInDays(8) + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\","
                        + "\"responseOptions\":[\"Alpha\",\"Beta\"]}}")
                .andExpect(status().isCreated())
                .andReturn();
        int otherEventId = JsonPath.read(otherEvent.getResponse().getContentAsString(), "$.id");
        int otherOption = optionId(otherEventId, "Alpha");

        putVote(group, bob, eventId, firstDateId, "{\"optionId\":" + otherOption + "}")
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Invalid vote option"));

        assertThat(voteOptionId(firstDateId, bob.id())).isEqualTo(inOption);

        putVote(group, alice, eventId, firstDateId, "{\"optionId\":" + inOption + "}")
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dates[0].votes", hasSize(2)))
                .andExpect(jsonPath("$.dates[0].votes[*].memberId",
                        contains(alice.id(), bob.id())))
                .andExpect(jsonPath("$.dates[1].votes", hasSize(1)))
                .andExpect(jsonPath("$.dates[1].votes[0].memberId").value(bob.id()));
    }

    @Test
    void reVotingReplacesEarlierVoteAndLogsOnlyWhenChanged() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        String token = tokenFor(group.groupId(), group.groupName());
        String first = dateInDays(5);
        String second = dateInDays(6);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\","
                        + "\"responseOptions\":[\"In\",\"Out\"]}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int firstDateId = JsonPath.read(created.getResponse().getContentAsString(), "$.dates[0].id");
        int inOption = optionId(eventId, "In");
        int outOption = optionId(eventId, "Out");

        putVote(group, alice, eventId, firstDateId,
                "{\"optionId\":" + inOption + "}").andExpect(status().isOk());
        putVote(group, alice, eventId, firstDateId,
                "{\"optionId\":" + outOption + "}").andExpect(status().isOk());
        putVote(group, alice, eventId, firstDateId,
                "{\"optionId\":" + outOption + "}").andExpect(status().isOk());

        assertThat(voteRowsForDate(firstDateId)).isEqualTo(1);
        assertThat(voteOptionId(firstDateId, alice.id())).isEqualTo(outOption);
        assertThat(historyCount(group.groupId(), "EVENT_VOTE_CAST")).isEqualTo(2);

        mockMvc.perform(get("/api/groups/{name}/history", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.action=='EVENT_VOTE_CAST')]", hasSize(2)))
                .andExpect(jsonPath("$[0].details").value("Out"))
                .andExpect(jsonPath("$[1].details").value("In"))
                .andExpect(jsonPath("$[0].actorName").value(alice.name()));
    }

    @Test
    void addingDateSucceedsWhenAllowedAndRecordsHistory() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());
        String first = dateInDays(5);
        String second = dateInDays(6);
        String third = dateInDays(7);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        postDate(group, bob, eventId, "{\"date\":\"" + third + "\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.dates", hasSize(3)))
                .andExpect(jsonPath("$.dates[2].date").value(third))
                .andExpect(jsonPath("$.dates[2].addedByName").value(bob.name()));

        postDate(group, bob, eventId, "{\"date\":\"" + first + "\"}")
                .andExpect(status().isConflict())
                .andExpect(content().string("That date is already a candidate date"));

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dates", hasSize(3)))
                .andExpect(jsonPath("$.dates[2].date").value(third));

        assertThat(addedByMemberId(group.groupId(), eventId, third)).isEqualTo(bob.id());
        assertThat(historyCount(group.groupId(), "EVENT_DATE_ADDED")).isEqualTo(1);

        mockMvc.perform(get("/api/groups/{name}/history", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.action=='EVENT_DATE_ADDED')]", hasSize(1)))
                .andExpect(jsonPath("$[0].action").value("EVENT_DATE_ADDED"))
                .andExpect(jsonPath("$[0].actorName").value(bob.name()))
                .andExpect(jsonPath("$[0].details").value(third));
    }

    @Test
    void rejectsInvalidAddedDatesAndPastCutoff() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\","
                        + "\"responseOptions\":[\"In\",\"Out\"]}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int firstDateId = JsonPath.read(created.getResponse().getContentAsString(), "$.dates[0].id");
        int inOption = optionId(eventId, "In");

        postDate(group, bob, eventId, "{}")
                .andExpect(status().isBadRequest());
        postDate(group, bob, eventId, "{\"date\":\"" + dateInDays(-1) + "\"}")
                .andExpect(status().isBadRequest());
        postDate(group, bob, eventId, "{\"date\":\"" + dateInDays(366) + "\"}")
                .andExpect(status().isBadRequest());

        namedParameterJdbcTemplate.update("""
                        UPDATE events
                        SET voting_cutoff = now() - interval '1 hour'
                        WHERE id = :eventId
                          AND group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("groupId", group.groupId()));

        postDate(group, bob, eventId, "{\"date\":\"" + dateInDays(9) + "\"}")
                .andExpect(status().isConflict())
                .andExpect(content().string("Voting has closed for this event"));
        putVote(group, bob, eventId, firstDateId, "{\"optionId\":" + inOption + "}")
                .andExpect(status().isConflict())
                .andExpect(content().string("Voting has closed for this event"));

        assertThat(dateCount(eventId)).isEqualTo(2);
        assertThat(voteRowsForDate(firstDateId)).isZero();
        assertThat(historyCount(group.groupId(), "EVENT_DATE_ADDED")).isZero();
        assertThat(historyCount(group.groupId(), "EVENT_VOTE_CAST")).isZero();
    }

    @Test
    void addingDateIsForbiddenWhenMembersCannotAddDates() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\","
                        + "\"membersCanAddDates\":false}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        postDate(group, bob, eventId, "{\"date\":\"" + dateInDays(7) + "\"}")
                .andExpect(status().isForbidden())
                .andExpect(content().string("Members cannot add dates to this event"));

        assertThat(dateCount(eventId)).isEqualTo(2);
        assertThat(historyCount(group.groupId(), "EVENT_DATE_ADDED")).isZero();
    }

    @Test
    void rejectsAddingDateBeyondTwentyDateLimit() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + dateInDays(1) + "\",\"" + dateInDays(2) + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        for (int day = 3; day <= 20; day++) {
            postDate(group, bob, eventId, "{\"date\":\"" + dateInDays(day) + "\"}")
                    .andExpect(status().isCreated());
        }
        assertThat(dateCount(eventId)).isEqualTo(20);

        postDate(group, bob, eventId, "{\"date\":\"" + dateInDays(21) + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(content().string("An event may have at most 20 candidate dates"));
    }

    @Test
    void rejectsDateFromAnotherEventAndEventFromAnotherGroup() throws Exception {
        GroupFixture groupA = createGroup("Alice");
        GroupFixture groupB = createGroup("Bob");
        Member alice = groupA.members().get(0);
        Member bob = groupB.members().get(0);

        MvcResult eventA = postEvent(groupA, alice, "{\"title\":\"Event A\","
                        + "\"dates\":[\"" + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventAId = JsonPath.read(eventA.getResponse().getContentAsString(), "$.id");
        int eventAOption = optionId(eventAId, "Yes");

        MvcResult eventB = postEvent(groupA, alice, "{\"title\":\"Event B\","
                        + "\"dates\":[\"" + dateInDays(7) + "\",\"" + dateInDays(8) + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventBDateId = JsonPath.read(eventB.getResponse().getContentAsString(), "$.dates[0].id");

        putVote(groupA, alice, eventAId, eventBDateId, "{\"optionId\":" + eventAOption + "}")
                .andExpect(status().isNotFound())
                .andExpect(content().string("Event date not found"));

        postDate(groupB, bob, eventAId, "{\"date\":\"" + dateInDays(9) + "\"}")
                .andExpect(status().isNotFound())
                .andExpect(content().string("Event not found"));
        putVote(groupB, bob, eventAId, eventBDateId, "{\"optionId\":" + eventAOption + "}")
                .andExpect(status().isNotFound())
                .andExpect(content().string("Event not found"));

        assertThat(voteRowsForDate(eventBDateId)).isZero();
        assertThat(dateCount(eventAId)).isEqualTo(2);
    }

    @Test
    void votingOnSingleDateConfirmedEventIsRejected() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + dateInDays(5) + "\"]}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int dateId = JsonPath.read(created.getResponse().getContentAsString(), "$.dates[0].id");

        putVote(group, bob, eventId, dateId, "{\"optionId\":1}")
                .andExpect(status().isConflict())
                .andExpect(content().string("Voting is not open for this event"));
        postDate(group, bob, eventId, "{\"date\":\"" + dateInDays(6) + "\"}")
                .andExpect(status().isConflict())
                .andExpect(content().string("Voting is not open for this event"));

        assertThat(voteRowsForDate(dateId)).isZero();
        assertThat(dateCount(eventId)).isEqualTo(1);
    }

    @Test
    void addDateAndVoteRequireActingMemberHeader() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        String token = tokenFor(group.groupId(), group.groupName());

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int dateId = JsonPath.read(created.getResponse().getContentAsString(), "$.dates[0].id");

        mockMvc.perform(post("/api/groups/{name}/events/{eventId}/dates", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"" + dateInDays(7) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Acting member is required"));
        mockMvc.perform(put("/api/groups/{name}/events/{eventId}/dates/{dateId}/vote",
                        group.groupName(), eventId, dateId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"optionId\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Acting member is required"));

        assertThat(dateCount(eventId)).isEqualTo(2);
        assertThat(voteRowsForDate(dateId)).isZero();
    }


    @Test
    void rsvpCanBeSetUpdatedAndNormalisesNotGoing() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());

        MvcResult created = postEvent(group, alice,
                "{\"title\":\"Games night\",\"dates\":[\"" + dateInDays(5) + "\"]}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.rsvps", hasSize(0)))
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        putRsvp(group, bob, eventId, "{\"status\":\"GOING\",\"guestCount\":2}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rsvps", hasSize(1)))
                .andExpect(jsonPath("$.rsvps[0].memberId").value(bob.id()))
                .andExpect(jsonPath("$.rsvps[0].memberName").value(bob.name()))
                .andExpect(jsonPath("$.rsvps[0].status").value("GOING"))
                .andExpect(jsonPath("$.rsvps[0].guestCount").value(2));

        putRsvp(group, bob, eventId, "{\"status\":\"MAYBE\",\"guestCount\":1}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rsvps", hasSize(1)))
                .andExpect(jsonPath("$.rsvps[0].status").value("MAYBE"))
                .andExpect(jsonPath("$.rsvps[0].guestCount").value(1));

        putRsvp(group, bob, eventId, "{\"status\":\"NOT_GOING\",\"guestCount\":5}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rsvps", hasSize(1)))
                .andExpect(jsonPath("$.rsvps[0].status").value("NOT_GOING"))
                .andExpect(jsonPath("$.rsvps[0].guestCount").value(0));

        putRsvp(group, bob, eventId, "{\"status\":\"GOING\",\"guestCount\":11}")
                .andExpect(status().isBadRequest());
        putRsvp(group, bob, eventId, "{\"status\":\"GOING\",\"guestCount\":-1}")
                .andExpect(status().isBadRequest());
        putRsvp(group, bob, eventId, "{\"status\":\"GOING\",\"guestCount\":\"abc\"}")
                .andExpect(status().isBadRequest());
        putRsvp(group, bob, eventId, "{\"status\":\"NOT_GOING\",\"guestCount\":11}")
                .andExpect(status().isBadRequest());
        putRsvp(group, bob, eventId, "{\"status\":\"INVALID\",\"guestCount\":0}")
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Invalid RSVP status"));
        putRsvp(group, bob, eventId, "{\"guestCount\":0}")
                .andExpect(status().isBadRequest());

        assertThat(rsvpCount(eventId)).isEqualTo(1);
        assertThat(rsvpStatus(eventId, bob.id())).isEqualTo("NOT_GOING");
        assertThat(rsvpGuestCount(eventId, bob.id())).isZero();

        mockMvc.perform(get("/api/groups/{name}/events", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].rsvps", hasSize(1)))
                .andExpect(jsonPath("$[0].rsvps[0].memberName").value(bob.name()))
                .andExpect(jsonPath("$[0].rsvps[0].guestCount").value(0));

        mockMvc.perform(get("/api/groups/{name}", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events[0].rsvps[0].memberId").value(bob.id()))
                .andExpect(jsonPath("$.events[0].rsvps[0].guestCount").value(0));
    }

    @Test
    void rsvpIsRejectedUntilDateIsConfirmed() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String first = dateInDays(5);
        String second = dateInDays(6);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\","
                        + "\"resolutionMode\":\"MANUAL\"}}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int firstDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[0].id");

        putRsvp(group, bob, eventId, "{\"status\":\"GOING\",\"guestCount\":2}")
                .andExpect(status().isConflict())
                .andExpect(content().string("RSVPs open once the date is confirmed"));

        assertThat(rsvpCount(eventId)).isZero();
        assertThat(historyCount(group.groupId(), "EVENT_RSVP_SET")).isZero();

        postConfirm(group, alice, eventId, firstDateId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        putRsvp(group, bob, eventId, "{\"status\":\"GOING\",\"guestCount\":2}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rsvps", hasSize(1)))
                .andExpect(jsonPath("$.rsvps[0].status").value("GOING"))
                .andExpect(jsonPath("$.rsvps[0].guestCount").value(2));
    }

    @Test
    void eventResponseShowsAllRsvpsWithNamesAndGuestCounts() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob", "Carol");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        Member carol = group.members().get(2);
        String token = tokenFor(group.groupId(), group.groupName());

        MvcResult created = postEvent(group, alice,
                "{\"title\":\"Games night\",\"dates\":[\"" + dateInDays(5) + "\"]}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        putRsvp(group, bob, eventId, "{\"status\":\"GOING\",\"guestCount\":2}")
                .andExpect(status().isOk());
        putRsvp(group, carol, eventId, "{\"status\":\"MAYBE\",\"guestCount\":1}")
                .andExpect(status().isOk());
        putRsvp(group, alice, eventId, "{\"status\":\"NOT_GOING\",\"guestCount\":4}")
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rsvps", hasSize(3)))
                .andExpect(jsonPath("$.rsvps[0].memberId").value(alice.id()))
                .andExpect(jsonPath("$.rsvps[0].memberName").value(alice.name()))
                .andExpect(jsonPath("$.rsvps[0].status").value("NOT_GOING"))
                .andExpect(jsonPath("$.rsvps[0].guestCount").value(0))
                .andExpect(jsonPath("$.rsvps[1].memberId").value(bob.id()))
                .andExpect(jsonPath("$.rsvps[1].memberName").value(bob.name()))
                .andExpect(jsonPath("$.rsvps[1].status").value("GOING"))
                .andExpect(jsonPath("$.rsvps[1].guestCount").value(2))
                .andExpect(jsonPath("$.rsvps[2].memberId").value(carol.id()))
                .andExpect(jsonPath("$.rsvps[2].memberName").value(carol.name()))
                .andExpect(jsonPath("$.rsvps[2].status").value("MAYBE"))
                .andExpect(jsonPath("$.rsvps[2].guestCount").value(1));
    }

    @Test
    void rsvpHistoryIsLoggedOnlyWhenStatusOrGuestCountChanges() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());

        MvcResult created = postEvent(group, alice,
                "{\"title\":\"Games night\",\"dates\":[\"" + dateInDays(5) + "\"]}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        putRsvp(group, bob, eventId, "{\"status\":\"GOING\",\"guestCount\":2}")
                .andExpect(status().isOk());
        putRsvp(group, bob, eventId, "{\"status\":\"GOING\",\"guestCount\":2}")
                .andExpect(status().isOk());
        putRsvp(group, bob, eventId, "{\"status\":\"MAYBE\",\"guestCount\":2}")
                .andExpect(status().isOk());
        putRsvp(group, bob, eventId, "{\"status\":\"MAYBE\",\"guestCount\":2}")
                .andExpect(status().isOk());
        putRsvp(group, bob, eventId, "{\"status\":\"NOT_GOING\",\"guestCount\":4}")
                .andExpect(status().isOk());
        putRsvp(group, bob, eventId, "{\"status\":\"NOT_GOING\",\"guestCount\":6}")
                .andExpect(status().isOk());

        assertThat(historyCount(group.groupId(), "EVENT_RSVP_SET")).isEqualTo(3);

        mockMvc.perform(get("/api/groups/{name}/history", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.action=='EVENT_RSVP_SET')]", hasSize(3)))
                .andExpect(jsonPath("$[?(@.action=='EVENT_RSVP_SET')].actorName",
                        contains(bob.name(), bob.name(), bob.name())))
                .andExpect(jsonPath("$[?(@.action=='EVENT_RSVP_SET')].details",
                        contains("Games night: NOT_GOING, 0 guests",
                                "Games night: MAYBE, 2 guests",
                                "Games night: GOING, 2 guests")));
    }

    @Test
    void rsvpRequiresTokenActingMemberAndGroupScope() throws Exception {
        GroupFixture groupA = createGroup("Alice");
        GroupFixture groupB = createGroup("Bob");
        Member alice = groupA.members().get(0);
        Member bob = groupB.members().get(0);
        String tokenA = tokenFor(groupA.groupId(), groupA.groupName());

        MvcResult eventInA = postEvent(groupA, alice,
                "{\"title\":\"Event A\",\"dates\":[\"" + dateInDays(5) + "\"]}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventAId = JsonPath.read(eventInA.getResponse().getContentAsString(), "$.id");
        int eventBId = createEventFromJson(groupB, bob,
                "{\"title\":\"Event B\",\"dates\":[\"" + dateInDays(6) + "\"]}");

        mockMvc.perform(put("/api/groups/{name}/events/{eventId}/rsvp",
                        groupA.groupName(), eventAId)
                        .header("X-Convoke-Member", String.valueOf(alice.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"GOING\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(put("/api/groups/{name}/events/{eventId}/rsvp",
                        groupA.groupName(), eventAId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"GOING\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Acting member is required"));

        mockMvc.perform(put("/api/groups/{name}/events/{eventId}/rsvp",
                        groupA.groupName(), eventAId)
                        .header("Authorization", "Bearer " + tokenA)
                        .header("X-Convoke-Member", String.valueOf(bob.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"GOING\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Invalid acting member"));

        mockMvc.perform(put("/api/groups/{name}/events/{eventId}/rsvp",
                        groupA.groupName(), eventBId)
                        .header("Authorization", "Bearer " + tokenA)
                        .header("X-Convoke-Member", String.valueOf(alice.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"GOING\"}"))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Event not found"));

        mockMvc.perform(put("/api/groups/{name}/events/{eventId}/rsvp",
                        groupB.groupName(), eventAId)
                        .header("Authorization", "Bearer " + tokenA)
                        .header("X-Convoke-Member", String.valueOf(alice.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"GOING\"}"))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"));

        assertThat(rsvpCount(eventAId)).isZero();
        assertThat(rsvpCount(eventBId)).isZero();
        assertThat(historyCount(groupA.groupId(), "EVENT_RSVP_SET")).isZero();
    }

    @Test
    void nonProposerCancelsEventAndHistoryHasOneCancelledEntry() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());
        String first = dateInDays(5);
        String second = dateInDays(6);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\","
                        + "\"resolutionMode\":\"MANUAL\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        postCancel(group, bob, eventId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelledAt").value(notNullValue()))
                .andExpect(jsonPath("$.cancelledBy").value(bob.name()))
                .andExpect(jsonPath("$.archived").value(false));

        assertThat(historyCount(group.groupId(), "EVENT_CANCELLED")).isEqualTo(1);
        mockMvc.perform(get("/api/groups/{name}/history", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.action=='EVENT_CANCELLED')]", hasSize(1)))
                .andExpect(jsonPath("$[?(@.action=='EVENT_CANCELLED')].actorName",
                        contains(bob.name())))
                .andExpect(jsonPath("$[?(@.action=='EVENT_CANCELLED')].details",
                        contains("Games night")));

        postCancel(group, bob, eventId)
                .andExpect(status().isConflict())
                .andExpect(content().string("Event is already cancelled"));
        assertThat(historyCount(group.groupId(), "EVENT_CANCELLED")).isEqualTo(1);
    }

    @Test
    void cancellingConfirmedEventKeepsConfirmationFields() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);

        MvcResult created = postEvent(group, alice,
                "{\"title\":\"Games night\",\"dates\":[\"" + dateInDays(5) + "\"]}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int confirmedDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.confirmedDateId");

        postCancel(group, bob, eventId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.confirmedDateId").value(confirmedDateId))
                .andExpect(jsonPath("$.resolutionMethod").value("SINGLE_DATE"))
                .andExpect(jsonPath("$.cancelledBy").value(bob.name()));
    }

    @Test
    void cancelledEventRejectsVoteAddDateConfirmAndRsvp() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String first = dateInDays(5);
        String second = dateInDays(6);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoff() + "\","
                        + "\"resolutionMode\":\"MANUAL\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int firstDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[0].id");
        int yesOption = optionId(eventId, "Yes");

        postCancel(group, bob, eventId).andExpect(status().isOk());

        putVote(group, bob, eventId, firstDateId, "{\"optionId\":" + yesOption + "}")
                .andExpect(status().isConflict())
                .andExpect(content().string("Event is cancelled"));
        postDate(group, bob, eventId, "{\"date\":\"" + dateInDays(7) + "\"}")
                .andExpect(status().isConflict())
                .andExpect(content().string("Event is cancelled"));
        postConfirm(group, alice, eventId, firstDateId)
                .andExpect(status().isConflict())
                .andExpect(content().string("Event is cancelled"));
        putRsvp(group, bob, eventId, "{\"status\":\"GOING\",\"guestCount\":1}")
                .andExpect(status().isConflict())
                .andExpect(content().string("Event is cancelled"));

        assertThat(voteRowsForDate(firstDateId)).isZero();
        assertThat(dateCount(eventId)).isEqualTo(2);
        assertThat(historyCount(group.groupId(), "EVENT_VOTE_CAST")).isZero();
        assertThat(historyCount(group.groupId(), "EVENT_DATE_ADDED")).isZero();
        assertThat(historyCount(group.groupId(), "EVENT_DATE_CONFIRMED")).isZero();
        assertThat(historyCount(group.groupId(), "EVENT_RSVP_SET")).isZero();
    }

    @Test
    void cancelIsScopedToGroupAndEventOwner() throws Exception {
        GroupFixture groupA = createGroup("Alice");
        GroupFixture groupB = createGroup("Bob");
        Member alice = groupA.members().get(0);
        Member bob = groupB.members().get(0);
        String tokenA = tokenFor(groupA.groupId(), groupA.groupName());
        String tokenB = tokenFor(groupB.groupId(), groupB.groupName());

        int eventInA = createEvent(groupA, alice, "Event A");
        int eventInB = createEvent(groupB, bob, "Event B");

        mockMvc.perform(post("/api/groups/{name}/events/{eventId}/cancel",
                        groupA.groupName(), eventInA)
                        .header("Authorization", "Bearer " + tokenB)
                        .header("X-Convoke-Member", String.valueOf(bob.id())))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"));

        mockMvc.perform(post("/api/groups/{name}/events/{eventId}/cancel",
                        groupA.groupName(), eventInB)
                        .header("Authorization", "Bearer " + tokenA)
                        .header("X-Convoke-Member", String.valueOf(alice.id())))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Event not found"));

        assertThat(historyCount(groupA.groupId(), "EVENT_CANCELLED")).isZero();
        assertThat(historyCount(groupB.groupId(), "EVENT_CANCELLED")).isZero();
    }

    @Test
    void archivedIsFalseForFreshCancelAndTrueAfterCancellationAges() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());

        int eventId = createEvent(group, alice, "Games night");
        postCancel(group, bob, eventId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(false));

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(false));

        namedParameterJdbcTemplate.update("""
                        UPDATE events
                        SET cancelled_at = now() - interval '8 days'
                        WHERE id = :eventId
                          AND group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("groupId", group.groupId()));

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.archived").value(true));

        mockMvc.perform(get("/api/groups/{name}/events", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(eventId))
                .andExpect(jsonPath("$[0].status").value("CANCELLED"))
                .andExpect(jsonPath("$[0].archived").value(true));
    }

    @Test
    void nonProposerEditsEventAndNoOpEditWritesNoHistory() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());
        String first = dateInDays(5);
        String second = dateInDays(6);
        String originalCutoff = futureCutoffInDays(2);
        String newCutoff = futureCutoffInDays(3);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + originalCutoff + "\","
                        + "\"responseOptions\":[\"Yes\",\"No\"],"
                        + "\"resolutionMode\":\"AUTOMATIC\",\"membersCanAddDates\":true}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        String updateJson = "{\"title\":\"Games night 2\",\"description\":\"Bring snacks\","
                + "\"location\":\"The Blue Door\",\"allDay\":true,"
                + "\"votingConfig\":{\"votingCutoff\":\"" + newCutoff + "\","
                + "\"responseOptions\":[\"Yes\",\"No\"],"
                + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":false}}";

        putEvent(group, bob, eventId, updateJson)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Games night 2"))
                .andExpect(jsonPath("$.description").value("Bring snacks"))
                .andExpect(jsonPath("$.location").value("The Blue Door"))
                .andExpect(jsonPath("$.votingConfig.votingCutoff").value(newCutoff))
                .andExpect(jsonPath("$.votingConfig.responseOptions", contains("Yes", "No")))
                .andExpect(jsonPath("$.votingConfig.resolutionMode").value("MANUAL"))
                .andExpect(jsonPath("$.votingConfig.membersCanAddDates").value(false));

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Games night 2"))
                .andExpect(jsonPath("$.description").value("Bring snacks"))
                .andExpect(jsonPath("$.location").value("The Blue Door"))
                .andExpect(jsonPath("$.votingConfig.votingCutoff").value(newCutoff))
                .andExpect(jsonPath("$.votingConfig.resolutionMode").value("MANUAL"))
                .andExpect(jsonPath("$.votingConfig.membersCanAddDates").value(false));

        assertThat(historyCount(group.groupId(), "EVENT_UPDATED")).isEqualTo(1);
        assertThat(historyCount(group.groupId(), "EVENT_VOTES_RESET")).isZero();
        mockMvc.perform(get("/api/groups/{name}/history", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.action=='EVENT_UPDATED')]", hasSize(1)))
                .andExpect(jsonPath("$[?(@.action=='EVENT_UPDATED')].actorName",
                        contains(bob.name())))
                .andExpect(jsonPath("$[?(@.action=='EVENT_UPDATED')].details",
                        contains("title \"Games night\" -> \"Games night 2\"; description; "
                                + "location; voting cutoff; resolution mode; members can add dates")));

        putEvent(group, bob, eventId, updateJson).andExpect(status().isOk());
        assertThat(historyCount(group.groupId(), "EVENT_UPDATED")).isEqualTo(1);
    }

    @Test
    void editsVotingConfigWhenNoVotesAndRejectsInvalidUpdates() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String first = dateInDays(5);
        String second = dateInDays(6);
        String originalCutoff = futureCutoffInDays(2);
        String newCutoff = futureCutoffInDays(4);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + originalCutoff + "\","
                        + "\"responseOptions\":[\"Yes\",\"No\"],"
                        + "\"resolutionMode\":\"AUTOMATIC\",\"membersCanAddDates\":true}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        String validUpdate = "{\"title\":\"Games night 2\",\"allDay\":true,"
                + "\"votingConfig\":{\"votingCutoff\":\"" + newCutoff + "\","
                + "\"responseOptions\":[\"In\",\"Maybe\",\"Out\"],"
                + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":false}}";

        putEvent(group, bob, eventId, validUpdate)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votingConfig.votingCutoff").value(newCutoff))
                .andExpect(jsonPath("$.votingConfig.responseOptions",
                        contains("In", "Maybe", "Out")))
                .andExpect(jsonPath("$.votingConfig.resolutionMode").value("MANUAL"))
                .andExpect(jsonPath("$.votingConfig.membersCanAddDates").value(false));

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + tokenFor(group.groupId(),
                                group.groupName())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votingConfig.votingCutoff").value(newCutoff))
                .andExpect(jsonPath("$.votingConfig.responseOptions",
                        contains("In", "Maybe", "Out")))
                .andExpect(jsonPath("$.votingConfig.resolutionMode").value("MANUAL"))
                .andExpect(jsonPath("$.votingConfig.membersCanAddDates").value(false));
        assertThat(historyCount(group.groupId(), "EVENT_VOTES_RESET")).isZero();

        String config = "\"allDay\":true,\"votingConfig\":{\"votingCutoff\":\""
                + newCutoff + "\",\"responseOptions\":[\"In\",\"Maybe\",\"Out\"],"
                + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":false}";
        String past = Instant.now().minus(1, ChronoUnit.HOURS)
                .truncatedTo(ChronoUnit.SECONDS).toString();

        putEvent(group, bob, eventId, "{\"title\":\"Changed\",\"allDay\":true,"
                + "\"votingConfig\":{\"votingCutoff\":\"" + past + "\","
                + "\"responseOptions\":[\"In\",\"Maybe\",\"Out\"],"
                + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":false}}")
                .andExpect(status().isBadRequest())
                .andExpect(content().string("The voting cutoff must be in the future"));
        putEvent(group, bob, eventId, "{\"title\":\"   \"," + config + "}")
                .andExpect(status().isBadRequest())
                .andExpect(content().string("A title is required"));
        putEvent(group, bob, eventId, "{\"title\":\"Games night 2\",\"allDay\":true,"
                + "\"votingConfig\":{\"votingCutoff\":\"" + newCutoff + "\","
                + "\"responseOptions\":[\"In\",\"in\"],"
                + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":false}}")
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Response options must be unique ignoring case"));
        putEvent(group, bob, eventId, "{\"title\":\"Games night 2\",\"allDay\":true,"
                + "\"votingConfig\":{\"votingCutoff\":\"" + newCutoff + "\","
                + "\"responseOptions\":[\"A\",\"B\",\"C\",\"D\",\"E\",\"F\",\"G\"],"
                + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":false}}")
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Between 2 and 6 response options are required"));
        putEvent(group, bob, eventId, "{\"title\":\"Games night 2\",\"allDay\":true}")
                .andExpect(status().isBadRequest())
                .andExpect(content().string("A proposed event requires voting settings"));

        assertThat(historyCount(group.groupId(), "EVENT_UPDATED")).isEqualTo(1);
        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + tokenFor(group.groupId(),
                                group.groupName())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Games night 2"))
                .andExpect(jsonPath("$.votingConfig.responseOptions",
                        contains("In", "Maybe", "Out")))
                .andExpect(jsonPath("$.votingConfig.resolutionMode").value("MANUAL"));
    }

    @Test
    void createEventStoresDefaultResolutionSettingsWhenOmitted() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        String token = tokenFor(group.groupId(), group.groupName());
        String cutoff = futureCutoff();

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\"}}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.votingConfig.consensusRule").value("MOST_VOTES"))
                .andExpect(jsonPath("$.votingConfig.earlyEndEnabled").value(true))
                .andExpect(jsonPath("$.votingConfig.tieBreak").value("EARLIEST"))
                .andExpect(jsonPath("$.leadingDateId").value(nullValue()))
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votingConfig.consensusRule").value("MOST_VOTES"))
                .andExpect(jsonPath("$.votingConfig.earlyEndEnabled").value(true))
                .andExpect(jsonPath("$.votingConfig.tieBreak").value("EARLIEST"));
    }

    @Test
    void createEventStoresCustomResolutionSettings() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        String token = tokenFor(group.groupId(), group.groupName());
        String cutoff = futureCutoff();

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"consensusRule\":\"ALL_YES\",\"earlyEndEnabled\":false,"
                        + "\"tieBreak\":\"LATEST\"}}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.votingConfig.consensusRule").value("ALL_YES"))
                .andExpect(jsonPath("$.votingConfig.earlyEndEnabled").value(false))
                .andExpect(jsonPath("$.votingConfig.tieBreak").value("LATEST"))
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votingConfig.consensusRule").value("ALL_YES"))
                .andExpect(jsonPath("$.votingConfig.earlyEndEnabled").value(false))
                .andExpect(jsonPath("$.votingConfig.tieBreak").value("LATEST"));
    }

    @Test
    void updateChangesResolutionSettingsAndLogsEachChangeInHistory() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());
        String cutoff = futureCutoffInDays(2);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"resolutionMode\":\"MANUAL\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        String updateJson = "{\"title\":\"Games night\",\"allDay\":true,"
                + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                + "\"responseOptions\":[\"Yes\",\"No\"],"
                + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":true,"
                + "\"consensusRule\":\"ALL_YES\",\"earlyEndEnabled\":false,"
                + "\"tieBreak\":\"LATEST\"}}";
        putEvent(group, bob, eventId, updateJson)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votingConfig.consensusRule").value("ALL_YES"))
                .andExpect(jsonPath("$.votingConfig.earlyEndEnabled").value(false))
                .andExpect(jsonPath("$.votingConfig.tieBreak").value("LATEST"));

        assertThat(historyCount(group.groupId(), "EVENT_UPDATED")).isEqualTo(1);
        mockMvc.perform(get("/api/groups/{name}/history", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.action=='EVENT_UPDATED')]", hasSize(1)))
                .andExpect(jsonPath("$[?(@.action=='EVENT_UPDATED')].actorName",
                        contains(bob.name())))
                .andExpect(jsonPath("$[?(@.action=='EVENT_UPDATED')].details", contains(
                        "consensus rule \"Most votes\" -> \"Everyone says yes\"; "
                                + "early end on -> off; tie-break \"Earliest date\" -> \"Latest date\"")));

        putEvent(group, bob, eventId, updateJson).andExpect(status().isOk());
        assertThat(historyCount(group.groupId(), "EVENT_UPDATED")).isEqualTo(1);
    }

    @Test
    void updateWithInvalidConsensusRuleOrTieBreakReturns400() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        String cutoff = futureCutoffInDays(2);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"resolutionMode\":\"AUTOMATIC\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        String base = "\"allDay\":true,\"votingConfig\":{\"votingCutoff\":\"" + cutoff
                + "\",\"responseOptions\":[\"Yes\",\"No\"],\"resolutionMode\":\"AUTOMATIC\","
                + "\"membersCanAddDates\":true,";
        putEvent(group, alice, eventId, "{\"title\":\"Games night\"," + base
                        + "\"consensusRule\":\"MAJORITY\"}}")
                .andExpect(status().isBadRequest())
                .andExpect(content().string("The consensus rule must be MOST_VOTES or ALL_YES"));
        putEvent(group, alice, eventId, "{\"title\":\"Games night\"," + base
                        + "\"tieBreak\":\"MIDDLE\"}}")
                .andExpect(status().isBadRequest())
                .andExpect(content().string("The tie-break must be EARLIEST or LATEST"));
        assertThat(historyCount(group.groupId(), "EVENT_UPDATED")).isZero();

        postEvent(group, alice, "{\"title\":\"New event\",\"dates\":[\""
                        + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"consensusRule\":\"MAJORITY\"}}")
                .andExpect(status().isBadRequest())
                .andExpect(content().string("The consensus rule must be MOST_VOTES or ALL_YES"));
        postEvent(group, alice, "{\"title\":\"New event\",\"dates\":[\""
                        + dateInDays(5) + "\",\"" + dateInDays(6) + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"tieBreak\":\"MIDDLE\"}}")
                .andExpect(status().isBadRequest())
                .andExpect(content().string("The tie-break must be EARLIEST or LATEST"));
        assertThat(eventCount(group.groupId())).isEqualTo(1);
    }

    @Test
    void changingSettingsKeepsVotesAndDoesNotRequireAcknowledgement() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String first = dateInDays(5);
        String second = dateInDays(6);
        String cutoff = futureCutoffInDays(2);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"responseOptions\":[\"In\",\"Out\"],"
                        + "\"resolutionMode\":\"MANUAL\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int firstDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[0].id");
        int secondDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[1].id");
        int inOption = optionId(eventId, "In");

        putVote(group, alice, eventId, firstDateId, "{\"optionId\":" + inOption + "}")
                .andExpect(status().isOk());
        putVote(group, bob, eventId, secondDateId, "{\"optionId\":" + inOption + "}")
                .andExpect(status().isOk());
        assertThat(voteCountForEvent(eventId)).isEqualTo(2);

        putEvent(group, bob, eventId, "{\"title\":\"Games night\",\"allDay\":true,"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"responseOptions\":[\"In\",\"Out\"],"
                        + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":true,"
                        + "\"consensusRule\":\"ALL_YES\",\"earlyEndEnabled\":false,"
                        + "\"tieBreak\":\"LATEST\"}}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votingConfig.consensusRule").value("ALL_YES"))
                .andExpect(jsonPath("$.votingConfig.earlyEndEnabled").value(false))
                .andExpect(jsonPath("$.votingConfig.tieBreak").value("LATEST"))
                .andExpect(jsonPath("$.dates[0].votes", hasSize(1)))
                .andExpect(jsonPath("$.dates[1].votes", hasSize(1)));

        assertThat(voteCountForEvent(eventId)).isEqualTo(2);
        assertThat(historyCount(group.groupId(), "EVENT_VOTES_RESET")).isZero();
        assertThat(historyCount(group.groupId(), "EVENT_UPDATED")).isEqualTo(1);
    }

    @Test
    void turningEarlyEndOnWhenEveryoneAlreadyVotedYesConfirmsImmediately() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String first = dateInDays(5);
        String second = dateInDays(6);
        String cutoff = futureCutoffInDays(2);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"resolutionMode\":\"AUTOMATIC\",\"earlyEndEnabled\":false}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int firstDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[0].id");
        int yes = optionId(eventId, "Yes");

        putVote(group, alice, eventId, firstDateId, "{\"optionId\":" + yes + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROPOSED"));
        putVote(group, bob, eventId, firstDateId, "{\"optionId\":" + yes + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.confirmedDateId").value(nullValue()));
        assertThat(dateConfirmation(group.groupId(), eventId)).isZero();

        putEvent(group, bob, eventId, "{\"title\":\"Games night\",\"allDay\":true,"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"responseOptions\":[\"Yes\",\"No\"],"
                        + "\"resolutionMode\":\"AUTOMATIC\",\"membersCanAddDates\":true,"
                        + "\"consensusRule\":\"MOST_VOTES\",\"earlyEndEnabled\":true,"
                        + "\"tieBreak\":\"EARLIEST\"}}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(firstDateId))
                .andExpect(jsonPath("$.confirmedAt").value(notNullValue()))
                .andExpect(jsonPath("$.resolutionMethod").value("CONSENSUS"))
                .andExpect(jsonPath("$.votingConfig.earlyEndEnabled").value(true));
        assertThat(historyCount(group.groupId(), "EVENT_DATE_CONFIRMED")).isEqualTo(1);
    }

    @Test
    void switchingToAllYesAfterPartialVotesThenCutoffUsesNewRule() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob", "Carol");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        Member carol = group.members().get(2);
        String first = dateInDays(5);
        String second = dateInDays(6);
        String cutoff = futureCutoffInDays(2);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"defaultDate\":\"" + second + "\","
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"resolutionMode\":\"AUTOMATIC\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int firstDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[0].id");
        int secondDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[1].id");
        int yes = optionId(eventId, "Yes");

        putVote(group, alice, eventId, firstDateId, "{\"optionId\":" + yes + "}")
                .andExpect(status().isOk());
        putVote(group, bob, eventId, firstDateId, "{\"optionId\":" + yes + "}")
                .andExpect(status().isOk());
        putVote(group, carol, eventId, secondDateId, "{\"optionId\":" + yes + "}")
                .andExpect(status().isOk());

        putEvent(group, alice, eventId, "{\"title\":\"Games night\",\"allDay\":true,"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"responseOptions\":[\"Yes\",\"No\"],"
                        + "\"resolutionMode\":\"AUTOMATIC\",\"membersCanAddDates\":true,"
                        + "\"consensusRule\":\"ALL_YES\",\"earlyEndEnabled\":true,"
                        + "\"tieBreak\":\"EARLIEST\"}}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.votingConfig.consensusRule").value("ALL_YES"));

        namedParameterJdbcTemplate.update("""
                        UPDATE events
                        SET voting_cutoff = now() - interval '1 hour'
                        WHERE id = :eventId
                          AND group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("groupId", group.groupId()));

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + tokenFor(group.groupId(),
                                group.groupName())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(secondDateId))
                .andExpect(jsonPath("$.resolutionMethod").value("NO_CONSENSUS"));
    }

    @Test
    void manualEventExposesLeadingDateFromRuleAndTieBreak() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());
        String first = dateInDays(5);
        String second = dateInDays(6);
        String cutoff = futureCutoffInDays(2);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"resolutionMode\":\"MANUAL\"}}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.leadingDateId").value(nullValue()))
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int firstDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[0].id");
        int secondDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[1].id");
        int yes = optionId(eventId, "Yes");

        putVote(group, alice, eventId, firstDateId, "{\"optionId\":" + yes + "}")
                .andExpect(status().isOk());
        putVote(group, bob, eventId, secondDateId, "{\"optionId\":" + yes + "}")
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.leadingDateId").value(firstDateId));
        mockMvc.perform(get("/api/groups/{name}/events", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id==" + eventId + ")].leadingDateId",
                        contains(firstDateId)));

        putEvent(group, alice, eventId, "{\"title\":\"Games night\",\"allDay\":true,"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"responseOptions\":[\"Yes\",\"No\"],"
                        + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":true,"
                        + "\"consensusRule\":\"MOST_VOTES\",\"earlyEndEnabled\":true,"
                        + "\"tieBreak\":\"LATEST\"}}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.leadingDateId").value(secondDateId));

        putEvent(group, alice, eventId, "{\"title\":\"Games night\",\"allDay\":true,"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"responseOptions\":[\"Yes\",\"No\"],"
                        + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":true,"
                        + "\"consensusRule\":\"ALL_YES\",\"earlyEndEnabled\":true,"
                        + "\"tieBreak\":\"LATEST\"}}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.leadingDateId").value(nullValue()));

        putVote(group, alice, eventId, secondDateId, "{\"optionId\":" + yes + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.leadingDateId").value(secondDateId));

        MvcResult autoCreated = postEvent(group, alice, "{\"title\":\"Automatic night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\"}}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.leadingDateId").value(nullValue()))
                .andReturn();
        int autoEventId = JsonPath.read(autoCreated.getResponse().getContentAsString(), "$.id");
        int autoFirstDateId = JsonPath.read(autoCreated.getResponse().getContentAsString(),
                "$.dates[0].id");
        int autoYes = optionId(autoEventId, "Yes");
        putVote(group, alice, autoEventId, autoFirstDateId, "{\"optionId\":" + autoYes + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.leadingDateId").value(nullValue()));

        postConfirm(group, alice, eventId, secondDateId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.leadingDateId").value(nullValue()));
        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.leadingDateId").value(nullValue()));
    }

    @Test
    void unchangedPastCutoffIsAcceptedOnUpdate() throws Exception {
        GroupFixture group = createGroup("Alice");
        Member alice = group.members().get(0);
        String first = dateInDays(5);
        String second = dateInDays(6);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoffInDays(2)
                        + "\",\"resolutionMode\":\"MANUAL\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        namedParameterJdbcTemplate.update("""
                        UPDATE events
                        SET voting_cutoff = now() - interval '1 hour'
                        WHERE id = :eventId
                          AND group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("groupId", group.groupId()));

        MvcResult fetched = mockMvc.perform(get("/api/groups/{name}/events/{eventId}",
                        group.groupName(), eventId)
                        .header("Authorization", "Bearer " + tokenFor(group.groupId(),
                                group.groupName())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andReturn();
        String storedCutoff = JsonPath.read(
                fetched.getResponse().getContentAsString(), "$.votingConfig.votingCutoff");

        putEvent(group, alice, eventId, "{\"title\":\"Games night 2\",\"allDay\":true,"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + storedCutoff + "\","
                        + "\"responseOptions\":[\"Yes\",\"No\"],"
                        + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":true}}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Games night 2"))
                .andExpect(jsonPath("$.votingConfig.votingCutoff").value(storedCutoff));
    }

    @Test
    void voteResetWarningRequiresAcknowledgementAndClearsVotes() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());
        String first = dateInDays(5);
        String second = dateInDays(6);
        String cutoff = futureCutoffInDays(2);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"responseOptions\":[\"In\",\"Out\"],"
                        + "\"resolutionMode\":\"MANUAL\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int firstDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[0].id");
        int secondDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[1].id");
        int inOption = optionId(eventId, "In");
        int outOption = optionId(eventId, "Out");

        putVote(group, bob, eventId, firstDateId, "{\"optionId\":" + inOption + "}")
                .andExpect(status().isOk());
        putVote(group, alice, eventId, secondDateId, "{\"optionId\":" + outOption + "}")
                .andExpect(status().isOk());
        assertThat(voteCountForEvent(eventId)).isEqualTo(2);

        String titleOnlyUpdate = "{\"title\":\"Games night 2\",\"allDay\":true,"
                + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                + "\"responseOptions\":[\"In\",\"Out\"],"
                + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":true}}";
        putEvent(group, bob, eventId, titleOnlyUpdate)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Games night 2"));
        assertThat(voteCountForEvent(eventId)).isEqualTo(2);
        assertThat(historyCount(group.groupId(), "EVENT_UPDATED")).isEqualTo(1);
        assertThat(historyCount(group.groupId(), "EVENT_VOTES_RESET")).isZero();

        String optionsChange = "{\"title\":\"Games night 2\",\"allDay\":true,"
                + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                + "\"responseOptions\":[\"Alpha\",\"Beta\"],"
                + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":true}}";
        putEvent(group, bob, eventId, optionsChange)
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("VOTE_RESET_REQUIRED"))
                .andExpect(jsonPath("$.voteCount").value(2));

        assertThat(voteCountForEvent(eventId)).isEqualTo(2);
        assertThat(historyCount(group.groupId(), "EVENT_UPDATED")).isEqualTo(1);
        assertThat(historyCount(group.groupId(), "EVENT_VOTES_RESET")).isZero();
        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votingConfig.responseOptions",
                        contains("In", "Out")))
                .andExpect(jsonPath("$.dates[0].votes", hasSize(1)))
                .andExpect(jsonPath("$.dates[1].votes", hasSize(1)));

        String acknowledgedChange = "{\"title\":\"Games night 2\",\"allDay\":true,"
                + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                + "\"responseOptions\":[\"Alpha\",\"Beta\"],"
                + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":true},"
                + "\"acknowledgeVoteReset\":true}";
        putEvent(group, bob, eventId, acknowledgedChange)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votingConfig.responseOptions",
                        contains("Alpha", "Beta")))
                .andExpect(jsonPath("$.dates[0].votes", hasSize(0)))
                .andExpect(jsonPath("$.dates[1].votes", hasSize(0)));

        assertThat(voteCountForEvent(eventId)).isZero();
        assertThat(historyCount(group.groupId(), "EVENT_UPDATED")).isEqualTo(2);
        assertThat(historyCount(group.groupId(), "EVENT_VOTES_RESET")).isEqualTo(1);
        mockMvc.perform(get("/api/groups/{name}/history", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.action=='EVENT_VOTES_RESET')]", hasSize(1)))
                .andExpect(jsonPath("$[?(@.action=='EVENT_VOTES_RESET')].actorName",
                        contains(bob.name())))
                .andExpect(jsonPath("$[?(@.action=='EVENT_VOTES_RESET')].details",
                        contains("2 votes")));
    }

    @Test
    void confirmedEventAllowsDetailsOnlyAndCancelledRejectsUpdate() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String token = tokenFor(group.groupId(), group.groupName());

        MvcResult created = postEvent(group, alice,
                "{\"title\":\"Games night\",\"dates\":[\"" + dateInDays(5) + "\"]}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int confirmedDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.confirmedDateId");

        String detailsUpdate = "{\"title\":\"Games night 2\",\"description\":\"Bring snacks\","
                + "\"location\":\"The Blue Door\",\"allDay\":false,"
                + "\"startTime\":\"19:00\",\"endTime\":\"21:00\"}";
        putEvent(group, bob, eventId, detailsUpdate)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedDateId").value(confirmedDateId))
                .andExpect(jsonPath("$.resolutionMethod").value("SINGLE_DATE"))
                .andExpect(jsonPath("$.title").value("Games night 2"))
                .andExpect(jsonPath("$.description").value("Bring snacks"))
                .andExpect(jsonPath("$.location").value("The Blue Door"))
                .andExpect(jsonPath("$.allDay").value(false))
                .andExpect(jsonPath("$.startTime").value("19:00:00"))
                .andExpect(jsonPath("$.endTime").value("21:00:00"));

        assertThat(historyCount(group.groupId(), "EVENT_UPDATED")).isEqualTo(1);
        mockMvc.perform(get("/api/groups/{name}/history", group.groupName())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.action=='EVENT_UPDATED')].actorName",
                        contains(bob.name())))
                .andExpect(jsonPath("$[?(@.action=='EVENT_UPDATED')].details",
                        contains("title \"Games night\" -> \"Games night 2\"; description; "
                                + "location; time")));

        putEvent(group, bob, eventId, "{\"title\":\"Games night 2\","
                        + "\"description\":\"Bring snacks\",\"location\":\"The Blue Door\","
                        + "\"allDay\":false,\"startTime\":\"19:00\",\"endTime\":\"21:00\","
                        + "\"votingConfig\":{\"votingCutoff\":\"" + futureCutoffInDays(2) + "\","
                        + "\"responseOptions\":[\"Yes\",\"No\"],"
                        + "\"resolutionMode\":\"AUTOMATIC\",\"membersCanAddDates\":true}}")
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Voting settings are read-only for a confirmed event"));
        assertThat(historyCount(group.groupId(), "EVENT_UPDATED")).isEqualTo(1);

        int cancelledEventId = createEvent(group, alice, "Cancelled night");
        postCancel(group, bob, cancelledEventId).andExpect(status().isOk());
        putEvent(group, bob, cancelledEventId,
                "{\"title\":\"Renamed\",\"allDay\":true}")
                .andExpect(status().isConflict())
                .andExpect(content().string("Event is cancelled"));
    }

    @Test
    void updateIsScopedToGroup() throws Exception {
        GroupFixture groupA = createGroup("Alice");
        GroupFixture groupB = createGroup("Bob");
        Member alice = groupA.members().get(0);
        Member bob = groupB.members().get(0);
        String tokenA = tokenFor(groupA.groupId(), groupA.groupName());
        String tokenB = tokenFor(groupB.groupId(), groupB.groupName());

        int eventInA = createEvent(groupA, alice, "Event A");
        int eventInB = createEvent(groupB, bob, "Event B");

        mockMvc.perform(put("/api/groups/{name}/events/{eventId}",
                        groupA.groupName(), eventInA)
                        .header("Authorization", "Bearer " + tokenB)
                        .header("X-Convoke-Member", String.valueOf(bob.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Hijacked\"}"))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Group not found"));

        mockMvc.perform(put("/api/groups/{name}/events/{eventId}",
                        groupA.groupName(), eventInB)
                        .header("Authorization", "Bearer " + tokenA)
                        .header("X-Convoke-Member", String.valueOf(alice.id()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Hijacked\"}"))
                .andExpect(status().isNotFound())
                .andExpect(content().string("Event not found"));

        assertThat(historyCount(groupA.groupId(), "EVENT_UPDATED")).isZero();
        assertThat(historyCount(groupB.groupId(), "EVENT_UPDATED")).isZero();
        assertThat(eventTitle(eventInA)).isEqualTo("Event A");
        assertThat(eventTitle(eventInB)).isEqualTo("Event B");
    }

    @Test
    void concurrentVoteAndOptionsChangeNeverLeavesDanglingVote() throws Exception {
        GroupFixture group = createGroup("Alice", "Bob");
        Member alice = group.members().get(0);
        Member bob = group.members().get(1);
        String first = dateInDays(5);
        String second = dateInDays(6);
        String cutoff = futureCutoffInDays(2);

        MvcResult created = postEvent(group, alice, "{\"title\":\"Games night\","
                        + "\"dates\":[\"" + first + "\",\"" + second + "\"],"
                        + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                        + "\"responseOptions\":[\"In\",\"Out\"],"
                        + "\"resolutionMode\":\"MANUAL\"}}")
                .andExpect(status().isCreated())
                .andReturn();
        int eventId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        int firstDateId = JsonPath.read(created.getResponse().getContentAsString(),
                "$.dates[0].id");
        int inOption = optionId(eventId, "In");

        String updateJson = "{\"title\":\"Games night\",\"allDay\":true,"
                + "\"votingConfig\":{\"votingCutoff\":\"" + cutoff + "\","
                + "\"responseOptions\":[\"Alpha\",\"Beta\"],"
                + "\"resolutionMode\":\"MANUAL\",\"membersCanAddDates\":true},"
                + "\"acknowledgeVoteReset\":true}";
        String voteJson = "{\"optionId\":" + inOption + "}";

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<MvcResult> updateFuture = executor.submit(() -> {
                ready.countDown();
                start.await(30, TimeUnit.SECONDS);
                return putEvent(group, alice, eventId, updateJson).andReturn();
            });
            Future<MvcResult> voteFuture = executor.submit(() -> {
                ready.countDown();
                start.await(30, TimeUnit.SECONDS);
                return putVote(group, bob, eventId, firstDateId, voteJson).andReturn();
            });
            assertThat(ready.await(30, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            MvcResult updateResult = updateFuture.get(30, TimeUnit.SECONDS);
            MvcResult voteResult = voteFuture.get(30, TimeUnit.SECONDS);
            assertThat(updateResult.getResponse().getStatus()).isEqualTo(200);
            int voteStatus = voteResult.getResponse().getStatus();
            assertThat(voteStatus).isIn(200, 400);
        } finally {
            executor.shutdownNow();
        }

        assertThat(danglingVoteCount(eventId)).isZero();
        mockMvc.perform(get("/api/groups/{name}/events/{eventId}", group.groupName(), eventId)
                        .header("Authorization", "Bearer " + tokenFor(group.groupId(),
                                group.groupName())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votingConfig.responseOptions",
                        contains("Alpha", "Beta")))
                .andExpect(jsonPath("$.dates[0].votes", hasSize(0)));
    }

    private org.springframework.test.web.servlet.ResultActions putEvent(GroupFixture group,
                                                                        Member actor,
                                                                        int eventId,
                                                                        String json) throws Exception {
        return mockMvc.perform(put("/api/groups/{name}/events/{eventId}",
                        group.groupName(), eventId)
                .header("Authorization", "Bearer " + tokenFor(group.groupId(), group.groupName()))
                .header("X-Convoke-Member", String.valueOf(actor.id()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private int voteCountForEvent(int eventId) {
        Integer count = namedParameterJdbcTemplate.queryForObject("""
                        SELECT count(*)
                        FROM event_date_votes v
                        JOIN event_dates d ON d.id = v.event_date_id
                        WHERE d.event_id = :eventId
                        """,
                new MapSqlParameterSource("eventId", eventId),
                Integer.class);
        return count != null ? count : 0;
    }

    private int danglingVoteCount(int eventId) {
        Integer count = namedParameterJdbcTemplate.queryForObject("""
                        SELECT count(*)
                        FROM event_date_votes v
                        JOIN event_dates d ON d.id = v.event_date_id
                        LEFT JOIN event_vote_options o
                            ON o.id = v.option_id
                           AND o.event_id = d.event_id
                        WHERE d.event_id = :eventId
                          AND o.id IS NULL
                        """,
                new MapSqlParameterSource("eventId", eventId),
                Integer.class);
        return count != null ? count : 0;
    }

    private String eventTitle(int eventId) {
        return namedParameterJdbcTemplate.queryForObject(
                "SELECT title FROM events WHERE id = :eventId",
                new MapSqlParameterSource("eventId", eventId),
                String.class);
    }

    private org.springframework.test.web.servlet.ResultActions postCancel(GroupFixture group,
                                                                          Member actor,
                                                                          int eventId) throws Exception {
        return mockMvc.perform(post("/api/groups/{name}/events/{eventId}/cancel",
                        group.groupName(), eventId)
                .header("Authorization", "Bearer " + tokenFor(group.groupId(), group.groupName()))
                .header("X-Convoke-Member", String.valueOf(actor.id())));
    }

    private org.springframework.test.web.servlet.ResultActions putRsvp(GroupFixture group,
                                                                      Member actor,
                                                                      int eventId,
                                                                      String json) throws Exception {
        return mockMvc.perform(put("/api/groups/{name}/events/{eventId}/rsvp",
                        group.groupName(), eventId)
                .header("Authorization", "Bearer " + tokenFor(group.groupId(), group.groupName()))
                .header("X-Convoke-Member", String.valueOf(actor.id()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private int rsvpCount(int eventId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM event_rsvps WHERE event_id = :eventId",
                new MapSqlParameterSource("eventId", eventId),
                Integer.class);
        return count != null ? count : 0;
    }

    private String rsvpStatus(int eventId, int memberId) {
        return namedParameterJdbcTemplate.queryForObject("""
                        SELECT status
                        FROM event_rsvps
                        WHERE event_id = :eventId
                          AND member_id = :memberId
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("memberId", memberId),
                String.class);
    }

    private int rsvpGuestCount(int eventId, int memberId) {
        Integer guestCount = namedParameterJdbcTemplate.queryForObject("""
                        SELECT guest_count
                        FROM event_rsvps
                        WHERE event_id = :eventId
                          AND member_id = :memberId
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("memberId", memberId),
                Integer.class);
        return guestCount != null ? guestCount : 0;
    }

    private org.springframework.test.web.servlet.ResultActions postConfirm(GroupFixture group,
                                                                         Member actor,
                                                                         int eventId,
                                                                         int dateId) throws Exception {
        return postConfirmJson(group, actor, eventId, "{\"dateId\":" + dateId + "}");
    }

    private org.springframework.test.web.servlet.ResultActions postConfirmJson(GroupFixture group,
                                                                             Member actor,
                                                                             int eventId,
                                                                             String json) throws Exception {
        return mockMvc.perform(post("/api/groups/{name}/events/{eventId}/confirm",
                        group.groupName(), eventId)
                .header("Authorization", "Bearer " + tokenFor(group.groupId(), group.groupName()))
                .header("X-Convoke-Member", String.valueOf(actor.id()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private org.springframework.test.web.servlet.ResultActions postDate(GroupFixture group,
                                                                        Member actor,
                                                                        int eventId,
                                                                        String json) throws Exception {
        return mockMvc.perform(post("/api/groups/{name}/events/{eventId}/dates",
                        group.groupName(), eventId)
                .header("Authorization", "Bearer " + tokenFor(group.groupId(), group.groupName()))
                .header("X-Convoke-Member", String.valueOf(actor.id()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private org.springframework.test.web.servlet.ResultActions putVote(GroupFixture group,
                                                                      Member actor,
                                                                      int eventId,
                                                                      int dateId,
                                                                      String json) throws Exception {
        return mockMvc.perform(put("/api/groups/{name}/events/{eventId}/dates/{dateId}/vote",
                        group.groupName(), eventId, dateId)
                .header("Authorization", "Bearer " + tokenFor(group.groupId(), group.groupName()))
                .header("X-Convoke-Member", String.valueOf(actor.id()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private int optionId(int eventId, String label) {
        Integer id = namedParameterJdbcTemplate.queryForObject("""
                        SELECT id
                        FROM event_vote_options
                        WHERE event_id = :eventId
                          AND label = :label
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("label", label),
                Integer.class);
        assertThat(id).isNotNull();
        return id;
    }

    private int voteRowsForDate(int eventDateId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM event_date_votes WHERE event_date_id = :eventDateId",
                new MapSqlParameterSource("eventDateId", eventDateId),
                Integer.class);
        return count != null ? count : 0;
    }

    private int voteOptionId(int eventDateId, int memberId) {
        Integer optionId = namedParameterJdbcTemplate.queryForObject("""
                        SELECT option_id
                        FROM event_date_votes
                        WHERE event_date_id = :eventDateId
                          AND member_id = :memberId
                        """,
                new MapSqlParameterSource()
                        .addValue("eventDateId", eventDateId)
                        .addValue("memberId", memberId),
                Integer.class);
        return optionId != null ? optionId : 0;
    }

    private int historyCount(int groupId, String action) {
        Integer count = namedParameterJdbcTemplate.queryForObject("""
                        SELECT count(*)
                        FROM group_history
                        WHERE group_id = :groupId
                          AND action = :action
                        """,
                new MapSqlParameterSource()
                        .addValue("groupId", groupId)
                        .addValue("action", action),
                Integer.class);
        return count != null ? count : 0;
    }

    private int dateCount(int eventId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM event_dates WHERE event_id = :eventId",
                new MapSqlParameterSource("eventId", eventId),
                Integer.class);
        return count != null ? count : 0;
    }

    private int addedByMemberId(int groupId, int eventId, String date) {
        Integer memberId = namedParameterJdbcTemplate.queryForObject("""
                        SELECT d.added_by_member_id
                        FROM event_dates d
                        JOIN events e ON e.id = d.event_id
                        WHERE d.event_id = :eventId
                          AND e.group_id = :groupId
                          AND d.proposed_date = CAST(:date AS date)
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("groupId", groupId)
                        .addValue("date", date),
                Integer.class);
        return memberId != null ? memberId : 0;
    }

    private int dateConfirmation(int groupId, int eventId) {
        Integer confirmedDateId = namedParameterJdbcTemplate.queryForObject("""
                        SELECT confirmed_date_id
                        FROM events
                        WHERE id = :eventId
                          AND group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("groupId", groupId),
                Integer.class);
        return confirmedDateId != null ? confirmedDateId : 0;
    }

    private List<Integer> activeDateMemberIds(int groupId, int eventId) {
        List<Integer> memberIds = namedParameterJdbcTemplate.queryForList("""
                        SELECT d.added_by_member_id
                        FROM event_dates d
                        JOIN events e ON e.id = d.event_id
                        WHERE d.event_id = :eventId
                          AND e.group_id = :groupId
                        ORDER BY d.proposed_date ASC
                        """,
                new MapSqlParameterSource()
                        .addValue("eventId", eventId)
                        .addValue("groupId", groupId),
                Integer.class);
        return memberIds;
    }

    private static String dateInDays(int days) {
        return LocalDate.now().plusDays(days).toString();
    }

    private int createEvent(GroupFixture group, Member actor, String title) throws Exception {
        return createEventFromJson(group, actor, "{\"title\":\"" + title + "\"}");
    }

    private int createEventFromJson(GroupFixture group, Member actor, String json) throws Exception {
        MvcResult created = postEvent(group, actor, json)
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(created.getResponse().getContentAsString(), "$.id");
    }

    private org.springframework.test.web.servlet.ResultActions postEvent(GroupFixture group,
                                                                         Member actor,
                                                                         String json) throws Exception {
        return mockMvc.perform(post("/api/groups/{name}/events", group.groupName())
                .header("Authorization", "Bearer " + tokenFor(group.groupId(), group.groupName()))
                .header("X-Convoke-Member", String.valueOf(actor.id()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private void setMemberTimeZone(int groupId, int memberId, String timeZone) {
        namedParameterJdbcTemplate.update("""
                        UPDATE members
                        SET time_zone = :timeZone
                        WHERE id = :memberId
                          AND group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("timeZone", timeZone)
                        .addValue("memberId", memberId)
                        .addValue("groupId", groupId));
    }

    private String eventTimeZone(int eventId) {
        return namedParameterJdbcTemplate.queryForObject(
                "SELECT time_zone FROM events WHERE id = :eventId",
                new MapSqlParameterSource("eventId", eventId),
                String.class);
    }

    private int eventCount(int groupId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM events WHERE group_id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                Integer.class);
        return count != null ? count : 0;
    }

    private int voteOptionCount(int groupId) {
        Integer count = namedParameterJdbcTemplate.queryForObject("""
                        SELECT count(*)
                        FROM event_vote_options o
                        JOIN events e ON e.id = o.event_id
                        WHERE e.group_id = :groupId
                        """,
                new MapSqlParameterSource("groupId", groupId),
                Integer.class);
        return count != null ? count : 0;
    }

    private static String futureCutoff() {
        return futureCutoffInDays(2);
    }

    private static String futureCutoffInDays(int days) {
        return Instant.now().plus(days, ChronoUnit.DAYS)
                .truncatedTo(ChronoUnit.SECONDS).toString();
    }

    private static Stream<String> invalidResponseOptions() {
        return Stream.of(
                "[\"Yes\",\"   \"]",
                "[\"Yes\",\"yes\"]",
                "[\"Yes\"]",
                "[\"A\",\"B\",\"C\",\"D\",\"E\",\"F\",\"G\"]",
                "[\"Yes\",\"" + "A".repeat(41) + "\"]");
    }

    private GroupFixture createGroup(String... memberNames) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String groupName = "CON26API-" + suffix;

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

        List<Member> members = new ArrayList<>();
        for (String name : memberNames) {
            String uniqueName = name + "-" + suffix;
            Integer memberId = namedParameterJdbcTemplate.queryForObject("""
                            INSERT INTO members (group_id, display_name, avatar, time_zone)
                            VALUES (:groupId, :displayName, 'default', 'UTC')
                            RETURNING id
                            """,
                    new MapSqlParameterSource()
                            .addValue("groupId", groupId)
                            .addValue("displayName", uniqueName),
                    Integer.class);
            assertThat(memberId).isNotNull();
            members.add(new Member(memberId, uniqueName));
        }

        return new GroupFixture(groupId, groupName, members);
    }

    private String tokenFor(int groupId, String groupName) {
        String sessionVersion = namedParameterJdbcTemplate.queryForObject(
                "SELECT session_version::text FROM groups WHERE id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                String.class);
        return jwtService.issue(groupId, groupName, sessionVersion);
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

    private record Member(int id, String name) {
    }

    private record GroupFixture(int groupId, String groupName, List<Member> members) {
    }
}

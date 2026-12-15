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
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
                .andExpect(jsonPath("$[0].action").value("EVENT_CREATED"))
                .andExpect(jsonPath("$[0].actorName").value(bob.name()))
                .andExpect(jsonPath("$[0].details").value("Games night"));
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
                .andExpect(jsonPath("$.dates[0].date").value(date));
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
        return Instant.now().plus(2, ChronoUnit.DAYS)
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
                            INSERT INTO members (group_id, display_name, avatar)
                            VALUES (:groupId, :displayName, 'default')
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

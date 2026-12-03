package com.convoke.services;

import com.convoke.models.groups.CreateGroupDTO;
import com.convoke.models.groups.GetGroupDTO;
import com.convoke.models.history.GroupHistoryAction;
import com.convoke.models.members.CreateMemberDTO;
import com.convoke.models.members.GetMemberDTO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Method;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GroupServiceTest {

    @Mock
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @Mock
    private BCryptPasswordEncoder passwordEncoder;

    @Mock
    private GroupHistoryService groupHistoryService;

    @InjectMocks
    private GroupService groupService;

    // ------------------------------------------------------------- secret rules

    @Test
    void rejectsNullSecret() {
        assertThrows(ResponseStatusException.class, () -> groupService.validateSecret(null, "Group password"));
    }

    @Test
    void rejectsBlankSecret() {
        assertThrows(ResponseStatusException.class, () -> groupService.validateSecret("   ", "Group password"));
    }

    @Test
    void rejectsShortSecret() {
        assertThrows(ResponseStatusException.class, () -> groupService.validateSecret("abc123", "Group password"));
    }

    @Test
    void rejectsSecretWithoutDigit() {
        assertThrows(ResponseStatusException.class, () -> groupService.validateSecret("secretabc", "Group password"));
    }

    @Test
    void rejectsSecretWithoutLetter() {
        assertThrows(ResponseStatusException.class, () -> groupService.validateSecret("12345678", "Group password"));
    }

    @Test
    void rejectsSecretOver72BytesIncludingMultibyte() {
        String multibyte = "a1" + "é".repeat(36);
        assertTrue(multibyte.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72);

        assertThrows(ResponseStatusException.class,
                () -> groupService.validateSecret(multibyte, "Admin passphrase"));
    }

    @Test
    void acceptsSecretAt72Bytes() {
        String boundary = "a".repeat(71) + "1";
        assertEquals(72, boundary.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);

        assertDoesNotThrow(() -> groupService.validateSecret(boundary, "Group password"));
    }

    @Test
    void rejectsNonAsciiLetterAndDigit() {
        // 8 chars, 24 bytes: passes the required/length/bytes checks so the
        // ASCII letter-and-digit rule is the branch that fires.
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.validateSecret("パスワード１２３", "Group password"));

        assertTrue(ex.getReason() != null && ex.getReason().contains("letter"));
    }

    @Test
    void acceptsValidSecret() {
        assertDoesNotThrow(() -> groupService.validateSecret("secret123", "Group password"));
    }

    @Test
    void acceptsSecretAtMinimumLength() {
        assertDoesNotThrow(() -> groupService.validateSecret("abcdefg1", "Group password"));
    }

    @Test
    void secretErrorReasonsNeverContainTheRawSecret() {
        String secret = "abcdefghijklmno";

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.validateSecret(secret, "Group password"));
        assertFalse(ex.getReason() != null && ex.getReason().contains(secret));

        String longSecret = "a1" + "é".repeat(36);
        ResponseStatusException byteEx = assertThrows(ResponseStatusException.class,
                () -> groupService.validateSecret(longSecret, "Admin passphrase"));
        assertFalse(byteEx.getReason() != null && byteEx.getReason().contains(longSecret));
    }

    @Test
    void rejectsPassphraseEqualToPassword() {
        assertThrows(ResponseStatusException.class,
                () -> groupService.validateSecretsDiffer("secret123", "secret123"));
    }

    @Test
    void acceptsDifferentPassphraseAndPassword() {
        assertDoesNotThrow(() -> groupService.validateSecretsDiffer("secret123", "another456"));
    }

    // -------------------------------------------------------- member name rules

    @Test
    void rejectsNullMemberList() {
        assertThrows(ResponseStatusException.class, () -> groupService.normalizeMemberNames(null));
    }

    @Test
    void rejectsEmptyMemberList() {
        assertThrows(ResponseStatusException.class, () -> groupService.normalizeMemberNames(List.of()));
    }

    @Test
    void rejectsBlankMemberName() {
        assertThrows(ResponseStatusException.class, () -> groupService.normalizeMemberNames(List.of("Alice", "   ")));
    }

    @Test
    void rejectsMemberNameLongerThan50Characters() {
        assertThrows(ResponseStatusException.class,
                () -> groupService.normalizeMemberNames(List.of("a".repeat(51))));
    }

    @Test
    void acceptsMemberNameAt50Characters() {
        String boundary = "a".repeat(50);

        assertEquals(List.of(boundary), groupService.normalizeMemberNames(List.of(boundary)));
    }

    @Test
    void rejectsNullMemberEntry() {
        assertThrows(ResponseStatusException.class,
                () -> groupService.normalizeMemberNames(Arrays.asList("Alice", null)));
    }

    @Test
    void rejectsCaseInsensitiveDuplicateNames() {
        assertThrows(ResponseStatusException.class,
                () -> groupService.normalizeMemberNames(List.of("Bob", " bob ")));
    }

    @Test
    void trimsMemberNames() {
        List<String> normalized = groupService.normalizeMemberNames(List.of(" Alice ", "Bob"));

        assertEquals(List.of("Alice", "Bob"), normalized);
    }

    @Test
    void rejectsMoreThan50Members() {
        List<String> names = new ArrayList<>();
        for (int i = 0; i <= 50; i++) {
            names.add("member" + i);
        }

        assertThrows(ResponseStatusException.class, () -> groupService.normalizeMemberNames(names));
    }

    @Test
    void acceptsExactly50Members() {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            names.add("member" + i);
        }

        assertEquals(50, groupService.normalizeMemberNames(names).size());
    }

    // --------------------------------------------------------------- DTO safety

    @Test
    void createGroupDtoToStringNeverExposesSecrets() {
        CreateGroupDTO dto = new CreateGroupDTO();
        dto.setName("MyGroup");
        dto.setPassword("secret123");
        dto.setAdminPassphrase("admin456");
        dto.setMemberNames(Arrays.asList("Alice", "Bob"));

        String rendered = dto.toString();

        assertTrue(rendered.contains("MyGroup"));
        assertTrue(rendered.contains("memberCount=2"));
        assertFalse(rendered.contains("secret123"));
        assertFalse(rendered.contains("admin456"));
    }

    // -------------------------------------------------------- group creation

    @Test
    void createGroupHashesSecretsAndPersistsMembers() throws Exception {
        CreateGroupDTO dto = buildValidDto();

        when(passwordEncoder.encode("secret123")).thenReturn("$2a$passwordHash");
        when(passwordEncoder.encode("admin456")).thenReturn("$2a$adminHash");

        SqlRowSet availability = emptyRowSet();
        SqlRowSet group = groupRow(9, "MyGroup");
        SqlRowSet alice = memberRow(101, 9, "Alice");
        SqlRowSet bob = memberRow(102, 9, "Bob");

        when(namedParameterJdbcTemplate.queryForRowSet(contains("SELECT id FROM groups"), any(SqlParameterSource.class)))
                .thenReturn(availability);
        when(namedParameterJdbcTemplate.queryForRowSet(contains("INSERT INTO groups"), any(SqlParameterSource.class)))
                .thenReturn(group);
        when(namedParameterJdbcTemplate.queryForRowSet(contains("INSERT INTO members"), any(SqlParameterSource.class)))
                .thenReturn(alice, bob);

        GetGroupDTO result = groupService.createGroup(dto);

        assertEquals(9, result.getId());
        assertEquals("MyGroup", result.getName());
        assertEquals(2, result.getMembers().size());
        assertEquals("Alice", result.getMembers().get(0).getDisplayName());
        assertEquals("Bob", result.getMembers().get(1).getDisplayName());
        assertEquals(9, result.getMembers().get(0).getGroupId());

        verify(passwordEncoder).encode("secret123");
        verify(passwordEncoder).encode("admin456");

        ArgumentCaptor<SqlParameterSource> groupParams = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(namedParameterJdbcTemplate).queryForRowSet(contains("INSERT INTO groups"), groupParams.capture());
        assertEquals("$2a$passwordHash", groupParams.getValue().getValue("passwordHash"));
        assertEquals("$2a$adminHash", groupParams.getValue().getValue("adminPassphraseHash"));
        assertNoRawSecretInParams(groupParams.getValue());

        ArgumentCaptor<SqlParameterSource> memberParams = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(namedParameterJdbcTemplate, times(2)).queryForRowSet(contains("INSERT INTO members"), memberParams.capture());
        for (SqlParameterSource params : memberParams.getAllValues()) {
            assertEquals("default", params.getValue("avatar"));
            assertNoRawSecretInParams(params);
        }
        assertEquals(List.of("Alice", "Bob"),
                memberParams.getAllValues().stream().map(p -> p.getValue("displayName")).toList());
    }

    @Test
    void createGroupRejectsMissingPassphraseBeforeAnyInsert() {
        CreateGroupDTO dto = buildValidDto();
        dto.setAdminPassphrase(null);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> groupService.createGroup(dto));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(namedParameterJdbcTemplate, passwordEncoder);
    }

    @Test
    void createGroupRejectsEmptyRosterBeforeAnyInsert() {
        CreateGroupDTO dto = buildValidDto();
        dto.setMemberNames(List.of());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> groupService.createGroup(dto));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(namedParameterJdbcTemplate, passwordEncoder);
    }

    @Test
    void createGroupRejectsDuplicateMemberNamesBeforeAnyInsert() {
        CreateGroupDTO dto = buildValidDto();
        dto.setMemberNames(List.of("Bob", " bob "));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> groupService.createGroup(dto));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(namedParameterJdbcTemplate, passwordEncoder);
    }

    @Test
    void createGroupPropagatesFailureFromSecondMemberInsert() throws Exception {
        CreateGroupDTO dto = buildValidDto();

        when(passwordEncoder.encode("secret123")).thenReturn("$2a$passwordHash");
        when(passwordEncoder.encode("admin456")).thenReturn("$2a$adminHash");

        SqlRowSet availability = emptyRowSet();
        SqlRowSet group = groupRow(9, "MyGroup");
        SqlRowSet alice = memberRow(101, 9, "Alice");

        when(namedParameterJdbcTemplate.queryForRowSet(contains("SELECT id FROM groups"), any(SqlParameterSource.class)))
                .thenReturn(availability);
        when(namedParameterJdbcTemplate.queryForRowSet(contains("INSERT INTO groups"), any(SqlParameterSource.class)))
                .thenReturn(group);
        when(namedParameterJdbcTemplate.queryForRowSet(contains("INSERT INTO members"), any(SqlParameterSource.class)))
                .thenReturn(alice)
                .thenThrow(new DuplicateKeyException("duplicate"));

        assertThrows(ResponseStatusException.class, () -> groupService.createGroup(dto));
    }

    @Test
    void createGroupIsTransactional() throws Exception {
        Method method = GroupService.class.getMethod("createGroup", CreateGroupDTO.class);

        assertNotNull(method.getAnnotation(Transactional.class));
    }

    @Test
    void createGroupReturns409WhenNameInsertHitsUniqueConstraint() {
        CreateGroupDTO dto = buildValidDto();

        when(passwordEncoder.encode("secret123")).thenReturn("$2a$passwordHash");
        when(passwordEncoder.encode("admin456")).thenReturn("$2a$adminHash");

        SqlRowSet availability = emptyRowSet();

        when(namedParameterJdbcTemplate.queryForRowSet(contains("SELECT id FROM groups"), any(SqlParameterSource.class)))
                .thenReturn(availability);
        when(namedParameterJdbcTemplate.queryForRowSet(contains("INSERT INTO groups"), any(SqlParameterSource.class)))
                .thenThrow(new DuplicateKeyException("duplicate key"));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> groupService.createGroup(dto));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertFalse(ex.getReason() != null && ex.getReason().contains("admin456"));
        assertFalse(ex.getReason() != null && ex.getReason().contains("$2a$adminHash"));
    }

    // ------------------------------------------------------------ add member

    @Test
    void addMemberPersistsDefaultAvatarAndRecordsHistory() {
        CreateMemberDTO dto = new CreateMemberDTO();
        dto.setDisplayName("  Alice  ");

        SqlRowSet group = groupRow(9, "MyGroup");
        when(namedParameterJdbcTemplate.queryForRowSet(contains("FROM groups"), any(SqlParameterSource.class)))
                .thenReturn(group);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("SELECT count(*) FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(2);
        SqlRowSet inserted = memberRow(101, 9, "Alice");
        when(namedParameterJdbcTemplate.queryForRowSet(contains("INSERT INTO members"), any(SqlParameterSource.class)))
                .thenReturn(inserted);

        GetMemberDTO result = groupService.addMember("MyGroup", 9, dto);

        assertEquals(101, result.getId());
        assertEquals("Alice", result.getDisplayName());
        assertEquals("default", result.getAvatar());

        verify(namedParameterJdbcTemplate).queryForRowSet(
                argThat(sql -> sql.contains("FROM groups") && sql.contains("FOR UPDATE")),
                any(SqlParameterSource.class));

        ArgumentCaptor<SqlParameterSource> insertParams = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(namedParameterJdbcTemplate).queryForRowSet(contains("INSERT INTO members"), insertParams.capture());
        assertEquals("Alice", insertParams.getValue().getValue("displayName"));
        assertEquals("default", insertParams.getValue().getValue("avatar"));

        verify(groupHistoryService).record(9, 101, GroupHistoryAction.MEMBER_ADDED, "Added Alice");
    }

    @Test
    void addMemberRejectsBlankNameWithoutInsertOrHistory() {
        CreateMemberDTO dto = new CreateMemberDTO();
        dto.setDisplayName("   ");

        SqlRowSet group = groupRow(9, "MyGroup");
        when(namedParameterJdbcTemplate.queryForRowSet(contains("FROM groups"), any(SqlParameterSource.class)))
                .thenReturn(group);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.addMember("MyGroup", 9, dto));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(namedParameterJdbcTemplate, never()).queryForRowSet(
                contains("INSERT INTO members"), any(SqlParameterSource.class));
        verify(groupHistoryService, never()).record(anyInt(), anyInt(), any(GroupHistoryAction.class), any());
    }

    @Test
    void addMemberRejectsNameLongerThan50CharactersWithoutInsertOrHistory() {
        CreateMemberDTO dto = new CreateMemberDTO();
        dto.setDisplayName("a".repeat(51));

        SqlRowSet group = groupRow(9, "MyGroup");
        when(namedParameterJdbcTemplate.queryForRowSet(contains("FROM groups"), any(SqlParameterSource.class)))
                .thenReturn(group);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.addMember("MyGroup", 9, dto));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(namedParameterJdbcTemplate, never()).queryForRowSet(
                contains("INSERT INTO members"), any(SqlParameterSource.class));
        verify(groupHistoryService, never()).record(anyInt(), anyInt(), any(GroupHistoryAction.class), any());
    }

    @Test
    void addMemberRejectsFullGroupWithoutInsertOrHistory() {
        CreateMemberDTO dto = new CreateMemberDTO();
        dto.setDisplayName("Alice");

        SqlRowSet group = groupRow(9, "MyGroup");
        when(namedParameterJdbcTemplate.queryForRowSet(contains("FROM groups"), any(SqlParameterSource.class)))
                .thenReturn(group);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("SELECT count(*) FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(50);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.addMember("MyGroup", 9, dto));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(namedParameterJdbcTemplate, never()).queryForRowSet(
                contains("INSERT INTO members"), any(SqlParameterSource.class));
        verify(groupHistoryService, never()).record(anyInt(), anyInt(), any(GroupHistoryAction.class), any());
    }

    @Test
    void addMemberMapsDuplicateNameToClientErrorWithoutHistory() {
        CreateMemberDTO dto = new CreateMemberDTO();
        dto.setDisplayName("Alice");

        SqlRowSet group = groupRow(9, "MyGroup");
        when(namedParameterJdbcTemplate.queryForRowSet(contains("FROM groups"), any(SqlParameterSource.class)))
                .thenReturn(group);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("SELECT count(*) FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(2);
        when(namedParameterJdbcTemplate.queryForRowSet(contains("INSERT INTO members"), any(SqlParameterSource.class)))
                .thenThrow(new DuplicateKeyException("duplicate"));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.addMember("MyGroup", 9, dto));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getReason() != null && ex.getReason().contains("unique"));
        verify(groupHistoryService, never()).record(anyInt(), anyInt(), any(GroupHistoryAction.class), any());
    }

    @Test
    void addMemberIsTransactional() {
        Method method = assertDoesNotThrow(() -> GroupService.class.getMethod(
                "addMember", String.class, int.class, CreateMemberDTO.class));

        Transactional transactional = method.getAnnotation(Transactional.class);
        assertNotNull(transactional);
        assertArrayEquals(new Class<?>[]{Exception.class}, transactional.rollbackFor());
    }

    // -------------------------------------------------------------- fixtures

    private void assertNoRawSecretInParams(SqlParameterSource params) {
        MapSqlParameterSource map = (MapSqlParameterSource) params;
        for (Object value : map.getValues().values()) {
            assertFalse("secret123".equals(value));
            assertFalse("admin456".equals(value));
        }
    }

    private CreateGroupDTO buildValidDto() {
        CreateGroupDTO dto = new CreateGroupDTO();
        dto.setName("MyGroup");
        dto.setPassword("secret123");
        dto.setAdminPassphrase("admin456");
        dto.setMemberNames(Arrays.asList("Alice", "Bob"));
        return dto;
    }

    private SqlRowSet emptyRowSet() {
        SqlRowSet rs = mock(SqlRowSet.class);
        when(rs.next()).thenReturn(false);
        return rs;
    }

    private SqlRowSet groupRow(int id, String name) {
        SqlRowSet rs = mock(SqlRowSet.class);
        when(rs.next()).thenReturn(true);
        when(rs.getInt("id")).thenReturn(id);
        when(rs.getString("name")).thenReturn(name);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.valueOf(LocalDateTime.of(2026, 1, 1, 12, 0)));
        return rs;
    }

    private SqlRowSet memberRow(int id, int groupId, String displayName) {
        SqlRowSet rs = mock(SqlRowSet.class);
        when(rs.next()).thenReturn(true);
        when(rs.getInt("id")).thenReturn(id);
        when(rs.getInt("group_id")).thenReturn(groupId);
        when(rs.getString("display_name")).thenReturn(displayName);
        when(rs.getString("avatar")).thenReturn("default");
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.valueOf(LocalDateTime.of(2026, 1, 1, 12, 0)));
        return rs;
    }
}

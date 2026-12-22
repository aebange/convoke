package com.convoke.services;

import com.convoke.models.groups.AdminActionDTO;
import com.convoke.models.groups.AdminCreateMemberDTO;
import com.convoke.models.groups.ChangeAdminPassphraseDTO;
import com.convoke.models.groups.ChangeGroupPasswordDTO;
import com.convoke.models.groups.CreateGroupDTO;
import com.convoke.models.groups.CreateGroupMemberDTO;
import com.convoke.models.groups.GetGroupDTO;
import com.convoke.models.groups.RenameGroupDTO;
import com.convoke.models.history.GroupHistoryAction;
import com.convoke.models.members.CreateMemberDTO;
import com.convoke.models.members.ActingMember;
import com.convoke.models.members.GetMemberDTO;
import com.convoke.models.members.UpdateMemberTimeZoneDTO;
import com.convoke.security.AdminThrottle;
import com.convoke.security.AdminThrottledException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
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
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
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

    @Mock
    private AdminThrottle adminThrottle;

    @InjectMocks
    private GroupService groupService;

    @BeforeEach
    void allowAdminAttempts() {
        lenient().when(adminThrottle.acquire(anyInt()))
                .thenReturn(AdminThrottle.Decision.permit());
    }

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
        assertThrows(ResponseStatusException.class,
                () -> groupService.normalizeMemberNames(List.of(rosterMember("Alice"), rosterMember("   "))));
    }

    @Test
    void rejectsMemberNameLongerThan50Characters() {
        assertThrows(ResponseStatusException.class,
                () -> groupService.normalizeMemberNames(List.of(rosterMember("a".repeat(51)))));
    }

    @Test
    void acceptsMemberNameAt50Characters() {
        String boundary = "a".repeat(50);

        List<CreateGroupMemberDTO> normalized = groupService.normalizeMemberNames(
                List.of(rosterMember(boundary)));

        assertEquals(List.of(boundary),
                normalized.stream().map(CreateGroupMemberDTO::getDisplayName).toList());
    }

    @Test
    void rejectsNullMemberEntry() {
        assertThrows(ResponseStatusException.class,
                () -> groupService.normalizeMemberNames(Arrays.asList(rosterMember("Alice"), null)));
    }

    @Test
    void rejectsCaseInsensitiveDuplicateNames() {
        assertThrows(ResponseStatusException.class,
                () -> groupService.normalizeMemberNames(
                        List.of(rosterMember("Bob"), rosterMember(" bob "))));
    }

    @Test
    void trimsMemberNames() {
        List<CreateGroupMemberDTO> normalized = groupService.normalizeMemberNames(
                List.of(rosterMember(" Alice "), rosterMember("Bob", "America/New_York")));

        assertEquals(List.of("Alice", "Bob"),
                normalized.stream().map(CreateGroupMemberDTO::getDisplayName).toList());
        assertEquals(List.of("Europe/London", "America/New_York"),
                normalized.stream().map(CreateGroupMemberDTO::getTimeZone).toList());
    }

    @Test
    void rejectsMoreThan50Members() {
        List<CreateGroupMemberDTO> names = new ArrayList<>();
        for (int i = 0; i <= 50; i++) {
            names.add(rosterMember("member" + i));
        }

        assertThrows(ResponseStatusException.class, () -> groupService.normalizeMemberNames(names));
    }

    @Test
    void acceptsExactly50Members() {
        List<CreateGroupMemberDTO> names = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            names.add(rosterMember("member" + i));
        }

        assertEquals(50, groupService.normalizeMemberNames(names).size());
    }

    @Test
    void validatesTimeZones() {
        assertEquals("Europe/London", groupService.validateTimeZone(" Europe/London "));
        assertEquals("UTC", groupService.validateTimeZone("UTC"));
        assertEquals("Etc/UTC", groupService.validateTimeZone("Etc/UTC"));
    }

    @Test
    void rejectsBlankUnknownAndOffsetTimeZones() {
        for (String zone : new String[]{null, "", "   ", "Not/AZone", "+02:00", "GMT+2", "GMT"}) {
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> groupService.validateTimeZone(zone));
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
            assertEquals("Invalid timezone", ex.getReason());
        }
    }

    // --------------------------------------------------------------- DTO safety

    @Test
    void createGroupDtoToStringNeverExposesSecrets() {
        CreateGroupDTO dto = new CreateGroupDTO();
        dto.setName("MyGroup");
        dto.setPassword("secret123");
        dto.setAdminPassphrase("admin456");
        dto.setMembers(Arrays.asList(rosterMember("Alice"), rosterMember("Bob")));

        String rendered = dto.toString();

        assertTrue(rendered.contains("MyGroup"));
        assertTrue(rendered.contains("memberCount=2"));
        assertFalse(rendered.contains("secret123"));
        assertFalse(rendered.contains("admin456"));
    }

    @Test
    void adminActionDtoToStringNeverExposesPassphrase() {
        AdminActionDTO dto = adminAction(101, "admin456");

        String rendered = dto.toString();

        assertTrue(rendered.contains("actorMemberId=101"));
        assertFalse(rendered.contains("admin456"));
        assertFalse(rendered.contains("adminPassphrase"));
    }

    // -------------------------------------------------------------- admin gate

    @Test
    void verifyAdminAcceptsCorrectPassphraseAndSameGroupActor() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);

        assertDoesNotThrow(() -> groupService.verifyAdmin("MyGroup", 9, adminAction(101, "admin456")));

        verify(adminThrottle).acquire(9);
        verify(adminThrottle).recordSuccess(9);
        verify(passwordEncoder).matches("admin456", "$2a$adminHash");

        ArgumentCaptor<SqlParameterSource> adminParams = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(namedParameterJdbcTemplate).queryForRowSet(
                argThat(sql -> sql.contains("admin_passphrase_hash")
                        && sql.contains("id = :groupId")
                        && sql.contains("lower(name) = lower(:name)")),
                adminParams.capture());
        assertEquals(9, adminParams.getValue().getValue("groupId"));
        assertEquals("MyGroup", adminParams.getValue().getValue("name"));

        ArgumentCaptor<SqlParameterSource> actorParams = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(namedParameterJdbcTemplate).queryForObject(
                argThat(sql -> sql.contains("FROM members")
                        && sql.contains("id = :actorMemberId")
                        && sql.contains("group_id = :groupId")),
                actorParams.capture(),
                eq(Integer.class));
        assertEquals(101, actorParams.getValue().getValue("actorMemberId"));
        assertEquals(9, actorParams.getValue().getValue("groupId"));
    }

    @Test
    void verifyAdminConsultsThrottleBeforeBcrypt() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(adminThrottle.acquire(9)).thenReturn(AdminThrottle.Decision.block(60));

        AdminThrottledException ex = assertThrows(AdminThrottledException.class,
                () -> groupService.verifyAdmin("MyGroup", 9, adminAction(101, "admin456")));

        assertEquals(60, ex.getRetryAfterSeconds());
        assertEquals("Too many failed attempts. Try again later.", ex.getMessage());
        verify(adminThrottle).acquire(9);
        verifyNoInteractions(passwordEncoder);
        verify(adminThrottle, never()).recordSuccess(anyInt());
        verify(namedParameterJdbcTemplate, never()).queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class));
    }

    @Test
    void verifyAdminRejectsWrongPassphraseBeforeActorLookup() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("wrong456", "$2a$adminHash")).thenReturn(false);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.verifyAdmin("MyGroup", 9, adminAction(101, "wrong456")));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verify(adminThrottle).acquire(9);
        verify(adminThrottle, never()).recordSuccess(anyInt());
        verify(namedParameterJdbcTemplate, never()).queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class));
    }

    @Test
    void verifyAdminRejectsMissingPassphrase() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.verifyAdmin("MyGroup", 9, adminAction(101, null)));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verify(adminThrottle).acquire(9);
        verify(adminThrottle, never()).recordSuccess(anyInt());
        verifyNoInteractions(passwordEncoder);
    }

    @Test
    void verifyAdminRejectsBlankPassphrase() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("   ", "$2a$adminHash")).thenReturn(false);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.verifyAdmin("MyGroup", 9, adminAction(101, "   ")));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verify(adminThrottle).acquire(9);
        verify(adminThrottle, never()).recordSuccess(anyInt());
        verify(namedParameterJdbcTemplate, never()).queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class));
    }

    @Test
    void verifyAdminRejectsMissingActor() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.verifyAdmin("MyGroup", 9, adminAction(null, "admin456")));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(namedParameterJdbcTemplate, never()).queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class));
    }

    @Test
    void verifyAdminRejectsActorFromAnotherGroup() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(0);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.verifyAdmin("MyGroup", 9, adminAction(101, "admin456")));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getReason() != null && ex.getReason().contains("acting member"));
    }

    @Test
    void verifyAdminRejectsAnotherGroupsPathBeforeCheckingPassphrase() {
        SqlRowSet noGroup = emptyRowSet();
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(noGroup);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.verifyAdmin("OtherGroup", 9, adminAction(101, "admin456")));

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        verifyNoInteractions(passwordEncoder);
    }

    // ------------------------------------------------------ admin mutations

    @Test
    void renameGroupUpdatesNameAndRecordsHistory() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("SELECT id, name, password_hash, admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);
        SqlRowSet noConflict = emptyRowSet();
        SqlRowSet renamedSession = sessionRow(9, "NewGroup", "new-session-version");
        when(namedParameterJdbcTemplate.queryForRowSet(
                argThat(sql -> sql != null && sql.contains("lower(name) = lower(:name)")
                        && !sql.contains("admin_passphrase_hash")),
                any(SqlParameterSource.class)))
                .thenReturn(noConflict);
        when(namedParameterJdbcTemplate.queryForRowSet(
                argThat(sql -> sql != null && sql.contains("UPDATE groups") && sql.contains("session_version")),
                any(SqlParameterSource.class)))
                .thenReturn(renamedSession);

        RenameGroupDTO dto = new RenameGroupDTO();
        dto.setActorMemberId(101);
        dto.setAdminPassphrase("admin456");
        dto.setNewName("  NewGroup  ");

        GroupSession result = groupService.renameGroup("MyGroup", 9, dto);

        assertEquals(9, result.id());
        assertEquals("NewGroup", result.name());
        assertEquals("new-session-version", result.sessionVersion());

        ArgumentCaptor<SqlParameterSource> updateParams = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(namedParameterJdbcTemplate).queryForRowSet(
                argThat(sql -> sql != null && sql.contains("UPDATE groups") && sql.contains("SET name")
                        && sql.contains("session_version = gen_random_uuid()")),
                updateParams.capture());
        assertEquals("NewGroup", updateParams.getValue().getValue("newName"));
        assertEquals(9, updateParams.getValue().getValue("groupId"));

        verify(groupHistoryService).record(
                9, 101, GroupHistoryAction.GROUP_RENAMED, "Renamed group from MyGroup to NewGroup");
    }

    @Test
    void renameGroupRejectsUnavailableNameWithoutUpdateOrHistory() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("SELECT id, name, password_hash, admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);
        SqlRowSet conflict = rowWithNextTrue();
        when(namedParameterJdbcTemplate.queryForRowSet(
                argThat(sql -> sql != null && sql.contains("lower(name) = lower(:name)")
                        && !sql.contains("admin_passphrase_hash")),
                any(SqlParameterSource.class)))
                .thenReturn(conflict);

        RenameGroupDTO dto = new RenameGroupDTO();
        dto.setActorMemberId(101);
        dto.setAdminPassphrase("admin456");
        dto.setNewName("TakenGroup");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.renameGroup("MyGroup", 9, dto));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(namedParameterJdbcTemplate, never()).queryForRowSet(
                contains("UPDATE groups"), any(SqlParameterSource.class));
        verify(namedParameterJdbcTemplate, never()).update(contains("UPDATE groups"), any(SqlParameterSource.class));
        verify(groupHistoryService, never()).record(anyInt(), anyInt(), any(GroupHistoryAction.class), any());
    }

    @Test
    void changeGroupPasswordUpdatesHashAndRecordsHistory() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);
        when(passwordEncoder.matches("newpass123", "$2a$adminHash")).thenReturn(false);
        when(passwordEncoder.encode("newpass123")).thenReturn("$2a$newGroupHash");
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);
        SqlRowSet changedSession = sessionRow(9, "MyGroup", "new-password-version");
        when(namedParameterJdbcTemplate.queryForRowSet(
                argThat(sql -> sql != null && sql.contains("UPDATE groups") && sql.contains("SET password_hash")),
                any(SqlParameterSource.class)))
                .thenReturn(changedSession);

        ChangeGroupPasswordDTO dto = new ChangeGroupPasswordDTO();
        dto.setActorMemberId(101);
        dto.setAdminPassphrase("admin456");
        dto.setNewPassword("newpass123");

        GroupSession result = groupService.changeGroupPassword("MyGroup", 9, dto);
        assertEquals("new-password-version", result.sessionVersion());

        ArgumentCaptor<SqlParameterSource> updateParams = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(namedParameterJdbcTemplate).queryForRowSet(
                argThat(sql -> sql != null && sql.contains("UPDATE groups") && sql.contains("SET password_hash")
                        && sql.contains("session_version = gen_random_uuid()")),
                updateParams.capture());
        assertEquals("$2a$newGroupHash", updateParams.getValue().getValue("passwordHash"));
        assertEquals(9, updateParams.getValue().getValue("groupId"));

        verify(groupHistoryService).record(
                9, 101, GroupHistoryAction.GROUP_PASSWORD_CHANGED, "Changed the group password");
    }

    @Test
    void changeGroupPasswordRejectsAdminPassphraseValueWithoutUpdateOrHistory() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("samepass123", "$2a$adminHash")).thenReturn(true);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);

        ChangeGroupPasswordDTO dto = new ChangeGroupPasswordDTO();
        dto.setActorMemberId(101);
        dto.setAdminPassphrase("samepass123");
        dto.setNewPassword("samepass123");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.changeGroupPassword("MyGroup", 9, dto));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(namedParameterJdbcTemplate, never()).queryForRowSet(contains("UPDATE groups"), any(SqlParameterSource.class));
        verify(namedParameterJdbcTemplate, never()).update(contains("UPDATE groups"), any(SqlParameterSource.class));
        verify(groupHistoryService, never()).record(anyInt(), anyInt(), any(GroupHistoryAction.class), any());
    }

    @Test
    void changeAdminPassphraseUpdatesHashAndRecordsHistory() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);
        when(passwordEncoder.matches("newadmin123", "$2a$groupHash")).thenReturn(false);
        when(passwordEncoder.encode("newadmin123")).thenReturn("$2a$newAdminHash");
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);
        SqlRowSet changedSession = sessionRow(9, "MyGroup", "new-passphrase-version");
        when(namedParameterJdbcTemplate.queryForRowSet(
                argThat(sql -> sql != null && sql.contains("UPDATE groups") && sql.contains("SET admin_passphrase_hash")),
                any(SqlParameterSource.class)))
                .thenReturn(changedSession);

        ChangeAdminPassphraseDTO dto = new ChangeAdminPassphraseDTO();
        dto.setActorMemberId(101);
        dto.setAdminPassphrase("admin456");
        dto.setNewAdminPassphrase("newadmin123");

        GroupSession result = groupService.changeAdminPassphrase("MyGroup", 9, dto);
        assertEquals("new-passphrase-version", result.sessionVersion());

        ArgumentCaptor<SqlParameterSource> updateParams = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(namedParameterJdbcTemplate).queryForRowSet(
                argThat(sql -> sql != null && sql.contains("UPDATE groups") && sql.contains("SET admin_passphrase_hash")
                        && sql.contains("session_version = gen_random_uuid()")),
                updateParams.capture());
        assertEquals("$2a$newAdminHash", updateParams.getValue().getValue("adminPassphraseHash"));
        assertEquals(9, updateParams.getValue().getValue("groupId"));

        verify(groupHistoryService).record(
                9, 101, GroupHistoryAction.ADMIN_PASSPHRASE_CHANGED, "Changed the admin passphrase");
    }

    @Test
    void changeAdminPassphraseRejectsGroupPasswordValueWithoutUpdateOrHistory() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);
        when(passwordEncoder.matches("newadmin123", "$2a$groupHash")).thenReturn(true);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);

        ChangeAdminPassphraseDTO dto = new ChangeAdminPassphraseDTO();
        dto.setActorMemberId(101);
        dto.setAdminPassphrase("admin456");
        dto.setNewAdminPassphrase("newadmin123");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.changeAdminPassphrase("MyGroup", 9, dto));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(namedParameterJdbcTemplate, never()).queryForRowSet(contains("UPDATE groups"), any(SqlParameterSource.class));
        verify(namedParameterJdbcTemplate, never()).update(contains("UPDATE groups"), any(SqlParameterSource.class));
        verify(groupHistoryService, never()).record(anyInt(), anyInt(), any(GroupHistoryAction.class), any());
    }

    @Test
    void addMemberAsAdminPersistsMemberAndAttributesHistoryToActor() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("SELECT id, name, password_hash, admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);
        SqlRowSet inserted = memberRow(102, 9, "Dana");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("INSERT INTO members"), any(SqlParameterSource.class)))
                .thenReturn(inserted);

        AdminCreateMemberDTO dto = new AdminCreateMemberDTO();
        dto.setActorMemberId(101);
        dto.setAdminPassphrase("admin456");
        dto.setDisplayName("  Dana  ");
        dto.setTimeZone("Europe/London");

        GetMemberDTO result = groupService.addMemberAsAdmin("MyGroup", 9, dto);

        assertEquals(102, result.getId());
        assertEquals("Dana", result.getDisplayName());
        assertEquals("Europe/London", result.getTimeZone());
        ArgumentCaptor<SqlParameterSource> insertParams = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(namedParameterJdbcTemplate).queryForRowSet(contains("INSERT INTO members"), insertParams.capture());
        assertEquals("Europe/London", insertParams.getValue().getValue("timeZone"));
        verify(groupHistoryService).record(
                9, 101, GroupHistoryAction.MEMBER_ADDED, "Added Dana");
    }

    @Test
    void addMemberAsAdminRejectsInvalidTimeZoneWithoutInsert() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("SELECT id, name, password_hash, admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("id = :actorMemberId"),
                any(SqlParameterSource.class),
                eq(Integer.class)))
                .thenReturn(1);

        for (String zone : new String[]{null, " ", "Not/AZone", "+02:00", "GMT+2"}) {
            AdminCreateMemberDTO dto = new AdminCreateMemberDTO();
            dto.setActorMemberId(101);
            dto.setAdminPassphrase("admin456");
            dto.setDisplayName("Dana");
            dto.setTimeZone(zone);

            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> groupService.addMemberAsAdmin("MyGroup", 9, dto));

            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
            assertEquals("Invalid timezone", ex.getReason());
        }
        verify(namedParameterJdbcTemplate, never()).queryForRowSet(
                contains("INSERT INTO members"), any(SqlParameterSource.class));
        verify(groupHistoryService, never()).record(anyInt(), anyInt(), any(GroupHistoryAction.class), any());
    }

    @Test
    void addMemberAsAdminMapsDuplicateNameWithoutHistory() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("SELECT id, name, password_hash, admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("INSERT INTO members"), any(SqlParameterSource.class)))
                .thenThrow(new DuplicateKeyException("duplicate"));

        AdminCreateMemberDTO dto = new AdminCreateMemberDTO();
        dto.setActorMemberId(101);
        dto.setAdminPassphrase("admin456");
        dto.setDisplayName("Alice");
        dto.setTimeZone("Europe/London");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.addMemberAsAdmin("MyGroup", 9, dto));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(groupHistoryService, never()).record(anyInt(), anyInt(), any(GroupHistoryAction.class), any());
    }

    @Test
    void addMemberAsAdminRejectsFullGroupWithoutHistory() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("SELECT id, name, password_hash, admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("id = :actorMemberId"),
                any(SqlParameterSource.class),
                eq(Integer.class)))
                .thenReturn(1);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("SELECT count(*) FROM members"),
                any(SqlParameterSource.class),
                eq(Integer.class)))
                .thenReturn(50);

        AdminCreateMemberDTO dto = new AdminCreateMemberDTO();
        dto.setActorMemberId(101);
        dto.setAdminPassphrase("admin456");
        dto.setDisplayName("Alice");
        dto.setTimeZone("Europe/London");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.addMemberAsAdmin("MyGroup", 9, dto));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(namedParameterJdbcTemplate, never()).queryForRowSet(
                contains("INSERT INTO members"), any(SqlParameterSource.class));
        verify(groupHistoryService, never()).record(anyInt(), anyInt(), any(GroupHistoryAction.class), any());
    }

    @Test
    void updateMemberTimeZoneUpdatesWithinGroupAndRecordsHistory() {
        SqlRowSet group = groupRow(9, "MyGroup");
        when(namedParameterJdbcTemplate.queryForRowSet(
                argThat(sql -> sql.contains("FROM groups") && sql.contains("FOR UPDATE")),
                any(SqlParameterSource.class)))
                .thenReturn(group);
        SqlRowSet updated = memberRow(101, 9, "Alice");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("UPDATE members"), any(SqlParameterSource.class)))
                .thenReturn(updated);

        UpdateMemberTimeZoneDTO dto = new UpdateMemberTimeZoneDTO();
        dto.setTimeZone(" America/New_York ");
        ActingMember actor = new ActingMember(101, "Alice", "Europe/London");

        GetMemberDTO result = groupService.updateMemberTimeZone("MyGroup", 9, 101, dto, actor);

        assertEquals(101, result.getId());
        assertEquals("Alice", result.getDisplayName());
        ArgumentCaptor<SqlParameterSource> params = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(namedParameterJdbcTemplate).queryForRowSet(contains("UPDATE members"), params.capture());
        assertEquals("America/New_York", params.getValue().getValue("timeZone"));
        assertEquals(101, params.getValue().getValue("memberId"));
        assertEquals(9, params.getValue().getValue("groupId"));
        verify(groupHistoryService).record(
                9, actor, GroupHistoryAction.MEMBER_TIMEZONE_CHANGED,
                "Changed timezone to America/New_York");
    }

    @Test
    void updateMemberTimeZoneRejectsInvalidTimeZoneWithoutUpdateOrHistory() {
        SqlRowSet group = groupRow(9, "MyGroup");
        when(namedParameterJdbcTemplate.queryForRowSet(
                argThat(sql -> sql.contains("FROM groups") && sql.contains("FOR UPDATE")),
                any(SqlParameterSource.class)))
                .thenReturn(group);

        for (String zone : new String[]{null, " ", "Not/AZone", "+02:00", "GMT+2"}) {
            UpdateMemberTimeZoneDTO dto = new UpdateMemberTimeZoneDTO();
            dto.setTimeZone(zone);

            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> groupService.updateMemberTimeZone(
                            "MyGroup", 9, 101, dto, new ActingMember(101, "Alice", "Europe/London")));

            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
            assertEquals("Invalid timezone", ex.getReason());
        }
        verify(namedParameterJdbcTemplate, never()).queryForRowSet(
                contains("UPDATE members"), any(SqlParameterSource.class));
        verify(groupHistoryService, never()).record(anyInt(), any(ActingMember.class),
                any(GroupHistoryAction.class), any());
    }

    @Test
    void updateMemberTimeZoneReturnsNotFoundForMemberOutsideGroup() {
        SqlRowSet group = groupRow(9, "MyGroup");
        when(namedParameterJdbcTemplate.queryForRowSet(
                argThat(sql -> sql.contains("FROM groups") && sql.contains("FOR UPDATE")),
                any(SqlParameterSource.class)))
                .thenReturn(group);
        SqlRowSet missing = emptyRowSet();
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("UPDATE members"), any(SqlParameterSource.class)))
                .thenReturn(missing);

        UpdateMemberTimeZoneDTO dto = new UpdateMemberTimeZoneDTO();
        dto.setTimeZone("UTC");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.updateMemberTimeZone(
                        "MyGroup", 9, 999, dto, new ActingMember(101, "Alice", "Europe/London")));

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        verify(groupHistoryService, never()).record(anyInt(), any(ActingMember.class),
                any(GroupHistoryAction.class), any());
    }

    @Test
    void removeMemberAsAdminDeletesMemberAndRecordsHistory() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("SELECT id, name, password_hash, admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        SqlRowSet target = memberNameRow("Bob");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("SELECT display_name"), any(SqlParameterSource.class)))
                .thenReturn(target);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM events"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(0);

        groupService.removeMemberAsAdmin("MyGroup", 9, 102, adminAction(101, "admin456"));

        verify(groupHistoryService).record(
                9, 101, GroupHistoryAction.MEMBER_REMOVED, "Removed Bob");
        verify(namedParameterJdbcTemplate).update(
                argThat(sql -> sql.contains("DELETE FROM members") && sql.contains("group_id = :groupId")),
                any(SqlParameterSource.class));
    }

    @Test
    void removeMemberAsAdminRejectsSelfRemoval() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("SELECT id, name, password_hash, admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.removeMemberAsAdmin("MyGroup", 9, 101, adminAction(101, "admin456")));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(namedParameterJdbcTemplate, never()).update(contains("DELETE FROM members"), any(SqlParameterSource.class));
        verify(groupHistoryService, never()).record(anyInt(), anyInt(), any(GroupHistoryAction.class), any());
    }

    @Test
    void removeMemberAsAdminRejectsMemberWithEvents() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("SELECT id, name, password_hash, admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        SqlRowSet target = memberNameRow("Bob");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("SELECT display_name"), any(SqlParameterSource.class)))
                .thenReturn(target);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM events"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.removeMemberAsAdmin("MyGroup", 9, 102, adminAction(101, "admin456")));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(namedParameterJdbcTemplate, never()).update(contains("DELETE FROM members"), any(SqlParameterSource.class));
        verify(groupHistoryService, never()).record(anyInt(), anyInt(), any(GroupHistoryAction.class), any());
    }

    @Test
    void removeMemberAsAdminRejectsMemberFromAnotherGroup() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("SELECT id, name, password_hash, admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        SqlRowSet noTarget = emptyRowSet();
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("SELECT display_name"), any(SqlParameterSource.class)))
                .thenReturn(noTarget);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.removeMemberAsAdmin("MyGroup", 9, 999, adminAction(101, "admin456")));

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        verify(namedParameterJdbcTemplate, never()).update(contains("DELETE FROM members"), any(SqlParameterSource.class));
        verify(groupHistoryService, never()).record(anyInt(), anyInt(), any(GroupHistoryAction.class), any());
    }

    @Test
    void deleteGroupAsAdminRecordsHistoryBeforeDeletingEventsAndGroup() {
        SqlRowSet adminGroup = adminGroupRow(9, "MyGroup", "$2a$adminHash");
        when(namedParameterJdbcTemplate.queryForRowSet(
                contains("SELECT id, name, password_hash, admin_passphrase_hash"), any(SqlParameterSource.class)))
                .thenReturn(adminGroup);
        when(passwordEncoder.matches("admin456", "$2a$adminHash")).thenReturn(true);
        when(namedParameterJdbcTemplate.queryForObject(
                contains("FROM members"), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);

        groupService.deleteGroupAsAdmin("MyGroup", 9, adminAction(101, "admin456"));

        InOrder inOrder = inOrder(groupHistoryService, namedParameterJdbcTemplate);
        inOrder.verify(groupHistoryService).record(
                9, 101, GroupHistoryAction.GROUP_DELETED, "Deleted group MyGroup");
        inOrder.verify(namedParameterJdbcTemplate).update(
                contains("DELETE FROM events"), any(SqlParameterSource.class));
        inOrder.verify(namedParameterJdbcTemplate).update(
                contains("DELETE FROM groups"), any(SqlParameterSource.class));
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
        assertEquals(List.of("Europe/London", "Europe/London"),
                memberParams.getAllValues().stream().map(p -> p.getValue("timeZone")).toList());
    }

    @Test
    void createGroupRejectsInvalidTimeZoneBeforeAnyInsert() {
        for (String zone : new String[]{"", "Not/AZone", "+02:00", "GMT+2"}) {
            CreateGroupDTO dto = buildValidDto();
            dto.setMembers(List.of(rosterMember("Alice", zone)));

            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> groupService.createGroup(dto));

            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
            assertEquals("Invalid timezone", ex.getReason());
        }
        verifyNoInteractions(namedParameterJdbcTemplate, passwordEncoder);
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
        dto.setMembers(List.of());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> groupService.createGroup(dto));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(namedParameterJdbcTemplate, passwordEncoder);
    }

    @Test
    void createGroupRejectsDuplicateMemberNamesBeforeAnyInsert() {
        CreateGroupDTO dto = buildValidDto();
        dto.setMembers(List.of(rosterMember("Bob"), rosterMember(" bob ")));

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
        dto.setTimeZone("Europe/London");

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
        assertEquals("Europe/London", insertParams.getValue().getValue("timeZone"));
        assertEquals("Europe/London", result.getTimeZone());

        verify(groupHistoryService).record(9, 101, GroupHistoryAction.MEMBER_ADDED, "Added Alice");
    }

    @Test
    void addMemberRejectsInvalidTimeZoneWithoutInsertOrHistory() {
        SqlRowSet group = groupRow(9, "MyGroup");
        when(namedParameterJdbcTemplate.queryForRowSet(contains("FROM groups"), any(SqlParameterSource.class)))
                .thenReturn(group);

        for (String zone : new String[]{null, " ", "Not/AZone", "+02:00", "GMT+2"}) {
            CreateMemberDTO dto = new CreateMemberDTO();
            dto.setDisplayName("Alice");
            dto.setTimeZone(zone);

            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> groupService.addMember("MyGroup", 9, dto));

            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
            assertEquals("Invalid timezone", ex.getReason());
        }
        verify(namedParameterJdbcTemplate, never()).queryForRowSet(
                contains("INSERT INTO members"), any(SqlParameterSource.class));
        verify(groupHistoryService, never()).record(anyInt(), anyInt(), any(GroupHistoryAction.class), any());
    }

    @Test
    void addMemberRejectsBlankNameWithoutInsertOrHistory() {
        CreateMemberDTO dto = new CreateMemberDTO();
        dto.setDisplayName("   ");
        dto.setTimeZone("Europe/London");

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
        dto.setTimeZone("Europe/London");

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
        dto.setTimeZone("Europe/London");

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
        dto.setTimeZone("Europe/London");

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

    private CreateGroupMemberDTO rosterMember(String displayName) {
        return rosterMember(displayName, "Europe/London");
    }

    private CreateGroupMemberDTO rosterMember(String displayName, String timeZone) {
        return new CreateGroupMemberDTO(displayName, timeZone);
    }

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
        dto.setMembers(Arrays.asList(rosterMember("Alice"), rosterMember("Bob")));
        return dto;
    }

    private AdminActionDTO adminAction(Integer actorMemberId, String adminPassphrase) {
        AdminActionDTO dto = new AdminActionDTO();
        dto.setActorMemberId(actorMemberId);
        dto.setAdminPassphrase(adminPassphrase);
        return dto;
    }

    private SqlRowSet adminGroupRow(int id, String name, String adminPassphraseHash) {
        SqlRowSet rs = mock(SqlRowSet.class);
        when(rs.next()).thenReturn(true);
        when(rs.getInt("id")).thenReturn(id);
        when(rs.getString("name")).thenReturn(name);
        when(rs.getString("password_hash")).thenReturn("$2a$groupHash");
        when(rs.getString("admin_passphrase_hash")).thenReturn(adminPassphraseHash);
        return rs;
    }

    private SqlRowSet emptyRowSet() {
        SqlRowSet rs = mock(SqlRowSet.class);
        when(rs.next()).thenReturn(false);
        return rs;
    }

    private SqlRowSet rowWithNextTrue() {
        SqlRowSet rs = mock(SqlRowSet.class);
        when(rs.next()).thenReturn(true);
        return rs;
    }

    private SqlRowSet sessionRow(int id, String name, String sessionVersion) {
        SqlRowSet rs = mock(SqlRowSet.class);
        when(rs.next()).thenReturn(true);
        when(rs.getInt("id")).thenReturn(id);
        when(rs.getString("name")).thenReturn(name);
        when(rs.getString("session_version")).thenReturn(sessionVersion);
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

    private SqlRowSet memberNameRow(String displayName) {
        SqlRowSet rs = mock(SqlRowSet.class);
        when(rs.next()).thenReturn(true);
        when(rs.getString("display_name")).thenReturn(displayName);
        return rs;
    }

    private SqlRowSet memberRow(int id, int groupId, String displayName) {
        SqlRowSet rs = mock(SqlRowSet.class);
        when(rs.next()).thenReturn(true);
        when(rs.getInt("id")).thenReturn(id);
        when(rs.getInt("group_id")).thenReturn(groupId);
        when(rs.getString("display_name")).thenReturn(displayName);
        when(rs.getString("avatar")).thenReturn("default");
        when(rs.getString("time_zone")).thenReturn("Europe/London");
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.valueOf(LocalDateTime.of(2026, 1, 1, 12, 0)));
        return rs;
    }
}

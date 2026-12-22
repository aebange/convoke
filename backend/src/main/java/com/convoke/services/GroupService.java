package com.convoke.services;

import com.convoke.models.groups.*;
import com.convoke.models.history.GroupHistoryAction;
import com.convoke.models.members.CreateMemberDTO;
import com.convoke.models.members.ActingMember;
import com.convoke.models.members.GetMemberDTO;
import com.convoke.models.members.UpdateMemberTimeZoneDTO;
import com.convoke.security.AdminThrottle;
import com.convoke.security.AdminThrottledException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class GroupService {

    private static final int NAME_MAX_LENGTH = 50;
    private static final Pattern NAME_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]+$");

    private static final int SECRET_MIN_LENGTH = 8;
    private static final int SECRET_MAX_BYTES = 72;
    private static final int MEMBER_NAME_MAX_LENGTH = 50;
    private static final int MEMBER_MAX_COUNT = 50;
    private static final int TIME_ZONE_MAX_LENGTH = 64;
    private static final Set<String> VALID_TIME_ZONES = Set.copyOf(ZoneId.getAvailableZoneIds());

    // Avatars are not collected at creation; CON-20 owns avatar selection.
    // "default" is a reserved sentinel meaning "no avatar chosen"; CON-20 must special-case it.
    private static final String DEFAULT_AVATAR = "default";

    private final NamedParameterJdbcTemplate namedParameterJdbcTemplate;
    private final BCryptPasswordEncoder passwordEncoder;
    private final GroupHistoryService groupHistoryService;
    private final AdminThrottle adminThrottle;

    private record AdminGroupContext(int id,
                                     String name,
                                     String passwordHash,
                                     String adminPassphraseHash) {

        @Override
        public String toString() {
            return "AdminGroupContext{id=" + id + ", name='" + name + "'}";
        }
    }

    public GroupService(NamedParameterJdbcTemplate namedParameterJdbcTemplate,
                        BCryptPasswordEncoder passwordEncoder,
                        GroupHistoryService groupHistoryService,
                        AdminThrottle adminThrottle) {
        this.namedParameterJdbcTemplate = namedParameterJdbcTemplate;
        this.passwordEncoder = passwordEncoder;
        this.groupHistoryService = groupHistoryService;
        this.adminThrottle = adminThrottle;
    }

    @Transactional(rollbackFor = Exception.class)
    public GetGroupDTO createGroup(CreateGroupDTO createGroupDTO) throws Exception {
        validateCreateGroupDTO(createGroupDTO);

        String name = createGroupDTO.getName().trim();
        List<CreateGroupMemberDTO> members = normalizeMemberNames(createGroupDTO.getMembers());

        assertGroupNameAvailable(name);

        String passwordHash = passwordEncoder.encode(createGroupDTO.getPassword());
        String adminPassphraseHash = passwordEncoder.encode(createGroupDTO.getAdminPassphrase());

        String sql = """
                INSERT INTO groups (name, password_hash, admin_passphrase_hash)
                VALUES (:name, :passwordHash, :adminPassphraseHash)
                RETURNING id, name, created_at
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("name", name)
                .addValue("passwordHash", passwordHash)
                .addValue("adminPassphraseHash", adminPassphraseHash);

        SqlRowSet rs;
        try {
            rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A group with that name already exists");
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unable to create group");
        }

        if (!rs.next()) {
            throw new RuntimeException("Group insert returned no row");
        }

        GetGroupDTO group = mapRowToGetGroupDTO(rs);
        group.setMembers(insertMembers(group.getId(), members));

        return group;
    }

    public GetGroupNameAvailabilityDTO checkGroupName(String name) throws Exception {
        String trimmed = name != null ? name.trim() : "";

        if (trimmed.isEmpty()) {
            return new GetGroupNameAvailabilityDTO(trimmed, false, false, "Name is required");
        }
        if (trimmed.length() > NAME_MAX_LENGTH) {
            return new GetGroupNameAvailabilityDTO(trimmed, false, false, "Name must be " + NAME_MAX_LENGTH + " characters or fewer");
        }
        if (!NAME_PATTERN.matcher(trimmed).matches()) {
            return new GetGroupNameAvailabilityDTO(trimmed, false, false, "Name may only contain letters, numbers, hyphens, and underscores");
        }

        String sql = "SELECT id FROM groups WHERE lower(name) = lower(:name)";

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("name", trimmed);

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);

        if (rs.next()) {
            return new GetGroupNameAvailabilityDTO(trimmed, true, false, "That name is already taken");
        }

        return new GetGroupNameAvailabilityDTO(trimmed, false, true, "Name is available");
    }

    @Transactional(readOnly = true)
    public void verifyAdmin(String name, int authenticatedGroupId, AdminActionDTO adminActionDTO) {
        AdminGroupContext group = fetchAdminGroup(name, authenticatedGroupId, false);
        assertAdminPassphrase(adminActionDTO, group);
        validateActingMember(group.id(), adminActionDTO);
    }

    @Transactional(rollbackFor = Exception.class)
    public GroupSession renameGroup(String name, int authenticatedGroupId, RenameGroupDTO renameGroupDTO) {
        AdminGroupContext group = fetchAdminGroup(name, authenticatedGroupId, true);
        assertAdminPassphrase(renameGroupDTO, group);
        int actorMemberId = validateActingMember(group.id(), renameGroupDTO);
        String newName = validateGroupName(renameGroupDTO.getNewName());

        assertRenamedGroupNameAvailable(newName, group.id());

        SqlRowSet rs;
        try {
            rs = namedParameterJdbcTemplate.queryForRowSet("""
                            UPDATE groups
                            SET name = :newName,
                                session_version = gen_random_uuid()
                            WHERE id = :groupId
                            RETURNING id, name, session_version
                            """,
                    new MapSqlParameterSource()
                            .addValue("newName", newName)
                            .addValue("groupId", group.id()));
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A group with that name already exists");
        }

        if (!rs.next()) {
            throw new RuntimeException("Group rename returned no row");
        }

        groupHistoryService.record(
                group.id(),
                actorMemberId,
                GroupHistoryAction.GROUP_RENAMED,
                "Renamed group from " + group.name() + " to " + newName);

        return mapRowToGroupSession(rs);
    }

    @Transactional(rollbackFor = Exception.class)
    public GroupSession changeGroupPassword(String name,
                                            int authenticatedGroupId,
                                            ChangeGroupPasswordDTO changeGroupPasswordDTO) {
        AdminGroupContext group = fetchAdminGroup(name, authenticatedGroupId, true);
        assertAdminPassphrase(changeGroupPasswordDTO, group);
        int actorMemberId = validateActingMember(group.id(), changeGroupPasswordDTO);

        String newPassword = changeGroupPasswordDTO.getNewPassword();
        validateSecret(newPassword, "Group password");
        if (passwordEncoder.matches(newPassword, group.adminPassphraseHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Admin passphrase must be different from the group password");
        }

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                        UPDATE groups
                        SET password_hash = :passwordHash,
                            session_version = gen_random_uuid()
                        WHERE id = :groupId
                        RETURNING id, name, session_version
                        """,
                new MapSqlParameterSource()
                        .addValue("passwordHash", passwordEncoder.encode(newPassword))
                        .addValue("groupId", group.id()));

        if (!rs.next()) {
            throw new RuntimeException("Group password change returned no row");
        }

        groupHistoryService.record(
                group.id(),
                actorMemberId,
                GroupHistoryAction.GROUP_PASSWORD_CHANGED,
                "Changed the group password");

        return mapRowToGroupSession(rs);
    }

    @Transactional(rollbackFor = Exception.class)
    public GroupSession changeAdminPassphrase(String name,
                                              int authenticatedGroupId,
                                              ChangeAdminPassphraseDTO changeAdminPassphraseDTO) {
        AdminGroupContext group = fetchAdminGroup(name, authenticatedGroupId, true);
        assertAdminPassphrase(changeAdminPassphraseDTO, group);
        int actorMemberId = validateActingMember(group.id(), changeAdminPassphraseDTO);

        String newAdminPassphrase = changeAdminPassphraseDTO.getNewAdminPassphrase();
        validateSecret(newAdminPassphrase, "Admin passphrase");
        if (passwordEncoder.matches(newAdminPassphrase, group.passwordHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Admin passphrase must be different from the group password");
        }

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                        UPDATE groups
                        SET admin_passphrase_hash = :adminPassphraseHash,
                            session_version = gen_random_uuid()
                        WHERE id = :groupId
                        RETURNING id, name, session_version
                        """,
                new MapSqlParameterSource()
                        .addValue("adminPassphraseHash", passwordEncoder.encode(newAdminPassphrase))
                        .addValue("groupId", group.id()));

        if (!rs.next()) {
            throw new RuntimeException("Admin passphrase change returned no row");
        }

        groupHistoryService.record(
                group.id(),
                actorMemberId,
                GroupHistoryAction.ADMIN_PASSPHRASE_CHANGED,
                "Changed the admin passphrase");

        return mapRowToGroupSession(rs);
    }

    // ------------------------------------------------------------------
    // Private helpers
    // ------------------------------------------------------------------

    void validateSecret(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, label + " is required");
        }
        if (value.length() < SECRET_MIN_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    label + " must be at least " + SECRET_MIN_LENGTH + " characters");
        }
        if (value.getBytes(StandardCharsets.UTF_8).length > SECRET_MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    label + " must be " + SECRET_MAX_BYTES + " bytes or fewer");
        }

        boolean hasLetter = false;
        boolean hasDigit = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                hasLetter = true;
            } else if (c >= '0' && c <= '9') {
                hasDigit = true;
            }
        }
        if (!hasLetter || !hasDigit) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    label + " must contain at least one letter and one number");
        }
    }

    void validateSecretsDiffer(String password, String adminPassphrase) {
        if (password != null && password.equals(adminPassphrase)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Admin passphrase must be different from the group password");
        }
    }

    private void assertAdminPassphrase(AdminActionDTO adminActionDTO, AdminGroupContext group) {
        AdminThrottle.Decision decision = adminThrottle.acquire(group.id());
        if (!decision.allowed()) {
            throw new AdminThrottledException(decision.retryAfterSeconds());
        }

        String rawPassphrase = adminActionDTO != null ? adminActionDTO.getAdminPassphrase() : null;
        if (rawPassphrase == null
                || !passwordEncoder.matches(rawPassphrase, group.adminPassphraseHash())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Incorrect admin passphrase");
        }
        adminThrottle.recordSuccess(group.id());
    }

    private int validateActingMember(int groupId, AdminActionDTO adminActionDTO) {
        Integer actorMemberId = adminActionDTO != null ? adminActionDTO.getActorMemberId() : null;
        if (actorMemberId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Acting member is required");
        }

        Integer count = namedParameterJdbcTemplate.queryForObject("""
                        SELECT count(*)
                        FROM members
                        WHERE id = :actorMemberId
                          AND group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("actorMemberId", actorMemberId)
                        .addValue("groupId", groupId),
                Integer.class);

        if (count == null || count == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid acting member");
        }
        return actorMemberId;
    }

    List<CreateGroupMemberDTO> normalizeMemberNames(List<CreateGroupMemberDTO> members) {
        if (members == null || members.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "At least one member name is required");
        }
        if (members.size() > MEMBER_MAX_COUNT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A group may have at most " + MEMBER_MAX_COUNT + " members");
        }

        List<CreateGroupMemberDTO> normalized = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (CreateGroupMemberDTO rawMember : members) {
            String name = normalizeMemberName(rawMember != null ? rawMember.getDisplayName() : null);
            String timeZone = validateTimeZone(rawMember != null ? rawMember.getTimeZone() : null);
            if (!seen.add(name.toLowerCase(Locale.ROOT))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Member names must be unique");
            }
            normalized.add(new CreateGroupMemberDTO(name, timeZone));
        }
        return normalized;
    }

    String validateTimeZone(String rawTimeZone) {
        String timeZone = rawTimeZone != null ? rawTimeZone.trim() : "";
        if (timeZone.isEmpty() || timeZone.length() > TIME_ZONE_MAX_LENGTH
                || !VALID_TIME_ZONES.contains(timeZone)
                || (!timeZone.equals("UTC") && !timeZone.contains("/"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid timezone");
        }
        return timeZone;
    }

    String normalizeMemberName(String rawName) {
        String name = rawName != null ? rawName.trim() : "";
        if (name.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Member name is required");
        }
        if (name.length() > MEMBER_NAME_MAX_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Member name must be " + MEMBER_NAME_MAX_LENGTH + " characters or fewer");
        }
        return name;
    }

    private void validateCreateGroupDTO(CreateGroupDTO dto) throws Exception {
        validateGroupName(dto.getName());
        validateSecret(dto.getPassword(), "Group password");
        validateSecret(dto.getAdminPassphrase(), "Admin passphrase");
        validateSecretsDiffer(dto.getPassword(), dto.getAdminPassphrase());
        normalizeMemberNames(dto.getMembers());
    }

    private String validateGroupName(String rawName) {
        String name = rawName != null ? rawName.trim() : "";

        if (name.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Group name is required");
        }
        if (name.length() > NAME_MAX_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Group name must be " + NAME_MAX_LENGTH + " characters or fewer");
        }
        if (!NAME_PATTERN.matcher(name).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Group name may only contain letters, numbers, hyphens, and underscores");
        }
        return name;
    }

    private void assertRenamedGroupNameAvailable(String name, int groupId) {
        String sql = """
                SELECT id
                FROM groups
                WHERE lower(name) = lower(:name)
                  AND id <> :groupId
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("name", name)
                .addValue("groupId", groupId);

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);

        if (rs.next()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A group with that name already exists");
        }
    }

    private void assertGroupNameAvailable(String name) throws Exception {
        String sql = "SELECT id FROM groups WHERE lower(name) = lower(:name)";

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("name", name);

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);

        if (rs.next()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A group with that name already exists");
        }
    }

    private GetGroupDTO mapRowToGetGroupDTO(SqlRowSet rs) {
        GetGroupDTO dto = new GetGroupDTO();
        dto.setId(rs.getInt("id"));
        dto.setName(rs.getString("name"));
        dto.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        return dto;
    }

    private GroupSession mapRowToGroupSession(SqlRowSet rs) {
        return new GroupSession(
                rs.getInt("id"),
                rs.getString("name"),
                rs.getString("session_version"));
    }

    private List<GetMemberDTO> insertMembers(int groupId, List<CreateGroupMemberDTO> memberInputs) {
        String sql = """
                INSERT INTO members (group_id, display_name, avatar, time_zone)
                VALUES (:groupId, :displayName, :avatar, :timeZone)
                RETURNING id, group_id, display_name, avatar, time_zone, created_at
                """;

        List<GetMemberDTO> members = new ArrayList<>();
        for (CreateGroupMemberDTO memberInput : memberInputs) {
            MapSqlParameterSource params = new MapSqlParameterSource()
                    .addValue("groupId", groupId)
                    .addValue("displayName", memberInput.getDisplayName())
                    .addValue("avatar", DEFAULT_AVATAR)
                    .addValue("timeZone", memberInput.getTimeZone());

            SqlRowSet rs;
            try {
                rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);
            } catch (DuplicateKeyException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Member names must be unique");
            } catch (DataIntegrityViolationException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unable to create group");
            }

            if (!rs.next()) {
                throw new RuntimeException("Member insert returned no row");
            }
            members.add(mapRowToGetMemberDTO(rs));
        }
        return members;
    }

    private GetMemberDTO mapRowToGetMemberDTO(SqlRowSet rs) {
        GetMemberDTO dto = new GetMemberDTO();
        dto.setId(rs.getInt("id"));
        dto.setGroupId(rs.getInt("group_id"));
        dto.setDisplayName(rs.getString("display_name"));
        dto.setAvatar(rs.getString("avatar"));
        dto.setTimeZone(rs.getString("time_zone"));
        dto.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        return dto;
    }

    public GetGroupDetailDTO getGroup(String name, int authenticatedGroupId) throws Exception {
        GetGroupDetailDTO group = fetchGroup(name, authenticatedGroupId);
        group.setMembers(fetchMembers(group.getId()));
        group.setEvents(fetchEvents(group.getId()));
        return group;
    }

    @Transactional(rollbackFor = Exception.class)
    public GetMemberDTO addMember(String name, int authenticatedGroupId, CreateMemberDTO createMemberDTO) {
        GetGroupDetailDTO group = fetchGroupForUpdate(name, authenticatedGroupId);
        String displayName = normalizeMemberName(createMemberDTO != null ? createMemberDTO.getDisplayName() : null);
        String timeZone = validateTimeZone(createMemberDTO != null ? createMemberDTO.getTimeZone() : null);

        if (fetchMemberCount(group.getId()) >= MEMBER_MAX_COUNT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A group may have at most " + MEMBER_MAX_COUNT + " members");
        }

        GetMemberDTO member = insertMember(group.getId(), displayName, timeZone);
        groupHistoryService.record(
                group.getId(),
                member.getId(),
                GroupHistoryAction.MEMBER_ADDED,
                "Added " + member.getDisplayName());
        return member;
    }

    @Transactional(rollbackFor = Exception.class)
    public GetMemberDTO addMemberAsAdmin(String name,
                                         int authenticatedGroupId,
                                         AdminCreateMemberDTO adminCreateMemberDTO) {
        AdminGroupContext group = fetchAdminGroup(name, authenticatedGroupId, true);
        assertAdminPassphrase(adminCreateMemberDTO, group);
        int actorMemberId = validateActingMember(group.id(), adminCreateMemberDTO);

        String displayName = normalizeMemberName(
                adminCreateMemberDTO != null ? adminCreateMemberDTO.getDisplayName() : null);
        String timeZone = validateTimeZone(
                adminCreateMemberDTO != null ? adminCreateMemberDTO.getTimeZone() : null);
        if (fetchMemberCount(group.id()) >= MEMBER_MAX_COUNT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A group may have at most " + MEMBER_MAX_COUNT + " members");
        }

        GetMemberDTO member = insertMember(group.id(), displayName, timeZone);
        groupHistoryService.record(
                group.id(),
                actorMemberId,
                GroupHistoryAction.MEMBER_ADDED,
                "Added " + member.getDisplayName());
        return member;
    }

    @Transactional(rollbackFor = Exception.class)
    public GetMemberDTO updateMemberTimeZone(String name,
                                             int authenticatedGroupId,
                                             int memberId,
                                             UpdateMemberTimeZoneDTO updateMemberTimeZoneDTO,
                                             ActingMember actor) {
        GetGroupDetailDTO group = fetchGroupForUpdate(name, authenticatedGroupId);
        String timeZone = validateTimeZone(
                updateMemberTimeZoneDTO != null ? updateMemberTimeZoneDTO.getTimeZone() : null);

        SqlRowSet rs;
        try {
            rs = namedParameterJdbcTemplate.queryForRowSet("""
                            UPDATE members
                            SET time_zone = :timeZone
                            WHERE id = :memberId
                              AND group_id = :groupId
                            RETURNING id, group_id, display_name, avatar, time_zone, created_at
                            """,
                    new MapSqlParameterSource()
                            .addValue("memberId", memberId)
                            .addValue("groupId", group.getId())
                            .addValue("timeZone", timeZone));
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid timezone");
        }

        if (!rs.next()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Member not found");
        }

        groupHistoryService.record(
                group.getId(),
                actor,
                GroupHistoryAction.MEMBER_TIMEZONE_CHANGED,
                "Changed timezone to " + timeZone);

        return mapRowToGetMemberDTO(rs);
    }

    @Transactional(rollbackFor = Exception.class)
    public void removeMemberAsAdmin(String name,
                                    int authenticatedGroupId,
                                    int memberId,
                                    AdminActionDTO adminActionDTO) {
        AdminGroupContext group = fetchAdminGroup(name, authenticatedGroupId, true);
        assertAdminPassphrase(adminActionDTO, group);
        int actorMemberId = validateActingMember(group.id(), adminActionDTO);

        if (memberId == actorMemberId) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The acting member cannot be removed");
        }

        String displayName = fetchMemberName(group.id(), memberId);
        Integer eventCount = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM events WHERE created_by = :memberId AND group_id = :groupId",
                new MapSqlParameterSource()
                        .addValue("memberId", memberId)
                        .addValue("groupId", group.id()),
                Integer.class);

        if (eventCount != null && eventCount > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Member cannot be removed while they have events");
        }

        groupHistoryService.record(
                group.id(),
                actorMemberId,
                GroupHistoryAction.MEMBER_REMOVED,
                "Removed " + displayName);

        namedParameterJdbcTemplate.update(
                "DELETE FROM members WHERE id = :memberId AND group_id = :groupId",
                new MapSqlParameterSource()
                        .addValue("memberId", memberId)
                        .addValue("groupId", group.id()));
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteGroupAsAdmin(String name,
                                   int authenticatedGroupId,
                                   AdminActionDTO adminActionDTO) {
        AdminGroupContext group = fetchAdminGroup(name, authenticatedGroupId, true);
        assertAdminPassphrase(adminActionDTO, group);
        int actorMemberId = validateActingMember(group.id(), adminActionDTO);

        groupHistoryService.record(
                group.id(),
                actorMemberId,
                GroupHistoryAction.GROUP_DELETED,
                "Deleted group " + group.name());

        namedParameterJdbcTemplate.update(
                "DELETE FROM events WHERE group_id = :groupId",
                new MapSqlParameterSource("groupId", group.id()));

        namedParameterJdbcTemplate.update(
                "DELETE FROM groups WHERE id = :groupId",
                new MapSqlParameterSource("groupId", group.id()));
    }

    private GetMemberDTO insertMember(int groupId, String displayName, String timeZone) {
        String sql = """
                INSERT INTO members (group_id, display_name, avatar, time_zone)
                VALUES (:groupId, :displayName, :avatar, :timeZone)
                RETURNING id, group_id, display_name, avatar, time_zone, created_at
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("groupId", groupId)
                .addValue("displayName", displayName)
                .addValue("avatar", DEFAULT_AVATAR)
                .addValue("timeZone", timeZone);

        SqlRowSet rs;
        try {
            rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Member names must be unique");
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unable to add member");
        }

        if (!rs.next()) {
            throw new RuntimeException("Member insert returned no row");
        }
        return mapRowToGetMemberDTO(rs);
    }

    private String fetchMemberName(int groupId, int memberId) {
        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet("""
                        SELECT display_name
                        FROM members
                        WHERE id = :memberId
                          AND group_id = :groupId
                        """,
                new MapSqlParameterSource()
                        .addValue("memberId", memberId)
                        .addValue("groupId", groupId));

        if (!rs.next()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Member not found");
        }
        return rs.getString("display_name");
    }

    private AdminGroupContext fetchAdminGroup(String name, int authenticatedGroupId, boolean forUpdate) {
        String sql = """
                SELECT id, name, password_hash, admin_passphrase_hash
                FROM groups
                WHERE id = :groupId
                  AND lower(name) = lower(:name)
                """ + (forUpdate ? " FOR UPDATE" : "");

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("groupId", authenticatedGroupId)
                .addValue("name", name);

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);

        if (!rs.next()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found");
        }

        return new AdminGroupContext(
                rs.getInt("id"),
                rs.getString("name"),
                rs.getString("password_hash"),
                rs.getString("admin_passphrase_hash"));
    }

    private GetGroupDetailDTO fetchGroup(String name, int authenticatedGroupId) throws Exception {
        return fetchGroup(name, authenticatedGroupId, false);
    }

    private GetGroupDetailDTO fetchGroupForUpdate(String name, int authenticatedGroupId) {
        return fetchGroup(name, authenticatedGroupId, true);
    }

    private GetGroupDetailDTO fetchGroup(String name, int authenticatedGroupId, boolean forUpdate) {
        String sql = """
                SELECT id, name, created_at
                FROM groups
                WHERE id = :groupId
                  AND lower(name) = lower(:name)
                """ + (forUpdate ? " FOR UPDATE" : "");

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("groupId", authenticatedGroupId)
                .addValue("name", name);

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);

        if (!rs.next()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found");
        }

        GetGroupDetailDTO dto = new GetGroupDetailDTO();
        dto.setId(rs.getInt("id"));
        dto.setName(rs.getString("name"));
        dto.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        return dto;
    }

    private int fetchMemberCount(int groupId) {
        Integer count = namedParameterJdbcTemplate.queryForObject(
                "SELECT count(*) FROM members WHERE group_id = :groupId",
                new MapSqlParameterSource("groupId", groupId),
                Integer.class);
        return count != null ? count : 0;
    }

    private List<GetMemberDTO> fetchMembers(int groupId) {
        String sql = """
                SELECT id, group_id, display_name, avatar, time_zone, created_at
                FROM members
                WHERE group_id = :groupId
                ORDER BY created_at ASC, id ASC
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("groupId", groupId);

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);

        List<GetMemberDTO> members = new ArrayList<>();
        while (rs.next()) {
            members.add(mapRowToGetMemberDTO(rs));
        }
        return members;
    }

    private List<GetGroupEventDTO> fetchEvents(int groupId) {
        String sql = """
                SELECT id, created_by, title, description, status, confirmed_date_id, created_at, updated_at
                FROM events
                WHERE group_id = :groupId
                ORDER BY created_at DESC
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("groupId", groupId);

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);

        List<GetGroupEventDTO> events = new ArrayList<>();
        while (rs.next()) {
            GetGroupEventDTO event = new GetGroupEventDTO();
            event.setId(rs.getInt("id"));
            event.setCreatedBy(rs.getInt("created_by"));
            event.setTitle(rs.getString("title"));
            event.setDescription(rs.getString("description"));
            event.setStatus(rs.getString("status"));
            event.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
            event.setUpdatedAt(rs.getTimestamp("updated_at").toLocalDateTime());

            int confirmedDateId = rs.getInt("confirmed_date_id");
            event.setConfirmedDateId(rs.wasNull() ? null : confirmedDateId);

            event.setDates(fetchEventDates(event.getId()));
            event.setRsvps(fetchEventRsvps(event.getId()));
            event.setComments(fetchEventComments(event.getId()));

            events.add(event);
        }
        return events;
    }

    private List<GetGroupEventDateDTO> fetchEventDates(int eventId) {
        String sql = "SELECT id, proposed_date FROM event_dates WHERE event_id = :eventId ORDER BY proposed_date ASC";

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId);

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);

        List<GetGroupEventDateDTO> dates = new ArrayList<>();
        while (rs.next()) {
            GetGroupEventDateDTO date = new GetGroupEventDateDTO();
            date.setId(rs.getInt("id"));
            date.setProposedDate(rs.getDate("proposed_date").toLocalDate());
            date.setVotes(fetchEventDateVotes(date.getId()));
            dates.add(date);
        }
        return dates;
    }

    private List<GetGroupEventDateVoteDTO> fetchEventDateVotes(int eventDateId) {
        String sql = """
                SELECT v.member_id, o.label AS vote
                FROM event_date_votes v
                JOIN event_vote_options o ON o.id = v.option_id
                WHERE v.event_date_id = :eventDateId
                ORDER BY v.member_id ASC
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventDateId", eventDateId);

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);

        List<GetGroupEventDateVoteDTO> votes = new ArrayList<>();
        while (rs.next()) {
            GetGroupEventDateVoteDTO vote = new GetGroupEventDateVoteDTO();
            vote.setMemberId(rs.getInt("member_id"));
            vote.setVote(rs.getString("vote"));
            votes.add(vote);
        }
        return votes;
    }

    private List<GetGroupEventRsvpDTO> fetchEventRsvps(int eventId) {
        String sql = "SELECT member_id, status, guest_count FROM event_rsvps WHERE event_id = :eventId";

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId);

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);

        List<GetGroupEventRsvpDTO> rsvps = new ArrayList<>();
        while (rs.next()) {
            GetGroupEventRsvpDTO rsvp = new GetGroupEventRsvpDTO();
            rsvp.setMemberId(rs.getInt("member_id"));
            rsvp.setStatus(rs.getString("status"));
            rsvp.setGuestCount(rs.getInt("guest_count"));
            rsvps.add(rsvp);
        }
        return rsvps;
    }

    private List<GetGroupEventCommentDTO> fetchEventComments(int eventId) {
        String sql = """
                SELECT id, member_id, body, created_at
                FROM comments
                WHERE event_id = :eventId
                ORDER BY created_at ASC
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventId", eventId);

        SqlRowSet rs = namedParameterJdbcTemplate.queryForRowSet(sql, params);

        List<GetGroupEventCommentDTO> comments = new ArrayList<>();
        while (rs.next()) {
            GetGroupEventCommentDTO comment = new GetGroupEventCommentDTO();
            comment.setId(rs.getInt("id"));
            comment.setMemberId(rs.getInt("member_id"));
            comment.setBody(rs.getString("body"));
            comment.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
            comments.add(comment);
        }
        return comments;
    }
}

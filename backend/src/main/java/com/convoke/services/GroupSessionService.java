package com.convoke.services;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;

/**
 * Looks up and compares a group's current session version. A missing group or a
 * mismatched version means the token is stale. No values are ever logged.
 */
@Service
public class GroupSessionService {

    private final NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    public GroupSessionService(NamedParameterJdbcTemplate namedParameterJdbcTemplate) {
        this.namedParameterJdbcTemplate = namedParameterJdbcTemplate;
    }

    public Optional<String> findSessionVersion(int groupId) {
        return namedParameterJdbcTemplate.queryForList(
                        "SELECT session_version::text FROM groups WHERE id = :groupId",
                        new MapSqlParameterSource("groupId", groupId),
                        String.class)
                .stream()
                .findFirst();
    }

    public boolean isCurrent(int groupId, String tokenVersion) {
        if (tokenVersion == null) {
            return false;
        }

        Optional<String> currentVersion = findSessionVersion(groupId);
        if (currentVersion.isEmpty()) {
            return false;
        }

        return MessageDigest.isEqual(
                currentVersion.get().getBytes(StandardCharsets.UTF_8),
                tokenVersion.getBytes(StandardCharsets.UTF_8));
    }
}

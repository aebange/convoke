package com.convoke.services;

import com.convoke.models.history.GroupHistoryAction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GroupHistoryServiceTest {

    @Mock
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @InjectMocks
    private GroupHistoryService groupHistoryService;

    @Test
    void recordsActorNameActionAndSafeDetails() {
        SqlRowSet actor = actorRow("Alice");
        when(namedParameterJdbcTemplate.queryForRowSet(contains("SELECT display_name"), any(SqlParameterSource.class)))
                .thenReturn(actor);

        groupHistoryService.record(9, 101, GroupHistoryAction.MEMBER_ADDED, "Added Alice");

        ArgumentCaptor<SqlParameterSource> lookupParams = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(namedParameterJdbcTemplate)
                .queryForRowSet(contains("SELECT display_name"), lookupParams.capture());
        assertEquals(9, lookupParams.getValue().getValue("groupId"));
        assertEquals(101, lookupParams.getValue().getValue("actorMemberId"));

        ArgumentCaptor<SqlParameterSource> params = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(namedParameterJdbcTemplate).update(contains("INSERT INTO group_history"), params.capture());
        assertEquals(9, params.getValue().getValue("groupId"));
        assertEquals(101, params.getValue().getValue("actorMemberId"));
        assertEquals("Alice", params.getValue().getValue("actorName"));
        assertEquals("MEMBER_ADDED", params.getValue().getValue("action"));
        assertEquals("Added Alice", params.getValue().getValue("details"));
    }

    @Test
    void rejectsUnknownOrCrossGroupActorWithoutInserting() {
        SqlRowSet missingActor = mock(SqlRowSet.class);
        when(missingActor.next()).thenReturn(false);
        when(namedParameterJdbcTemplate.queryForRowSet(contains("SELECT display_name"), any(SqlParameterSource.class)))
                .thenReturn(missingActor);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupHistoryService.record(9, 999, GroupHistoryAction.MEMBER_ADDED, null));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(namedParameterJdbcTemplate, never()).update(anyString(), any(SqlParameterSource.class));
    }

    @Test
    void requiresAnExistingCallerTransaction() throws Exception {
        Method method = GroupHistoryService.class.getMethod(
                "record", int.class, int.class, GroupHistoryAction.class, String.class);

        Transactional annotation = method.getAnnotation(Transactional.class);

        assertNotNull(annotation);
        assertEquals(Propagation.MANDATORY, annotation.propagation());
    }

    private SqlRowSet actorRow(String displayName) {
        SqlRowSet rs = mock(SqlRowSet.class);
        when(rs.next()).thenReturn(true);
        when(rs.getString("display_name")).thenReturn(displayName);
        return rs;
    }
}

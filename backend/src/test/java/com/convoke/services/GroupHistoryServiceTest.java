package com.convoke.services;

import com.convoke.models.history.GroupHistoryAction;
import com.convoke.models.members.ActingMember;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GroupHistoryServiceTest {

    @Mock
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @Mock
    private ActingMemberService actingMemberService;

    @InjectMocks
    private GroupHistoryService groupHistoryService;

    @Test
    void recordsActorNameActionAndSafeDetails() {
        when(actingMemberService.resolve(9, 101)).thenReturn(new ActingMember(101, "Alice", "Europe/London"));

        groupHistoryService.record(9, 101, GroupHistoryAction.MEMBER_ADDED, "Added Alice");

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
        when(actingMemberService.resolve(9, 999))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid acting member"));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupHistoryService.record(9, 999, GroupHistoryAction.MEMBER_ADDED, null));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(namedParameterJdbcTemplate, never()).update(anyString(), any(SqlParameterSource.class));
    }

    @Test
    void actingMemberOverloadWritesTheResolvedActor() {
        when(actingMemberService.resolve(9, 101)).thenReturn(new ActingMember(101, "Alice", "Europe/London"));

        groupHistoryService.record(9, new ActingMember(101, "Stale Name", "Europe/London"),
                GroupHistoryAction.MEMBER_ADDED, "Added Alice");

        ArgumentCaptor<SqlParameterSource> params = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(namedParameterJdbcTemplate).update(contains("INSERT INTO group_history"), params.capture());
        assertEquals(9, params.getValue().getValue("groupId"));
        assertEquals(101, params.getValue().getValue("actorMemberId"));
        assertEquals("Alice", params.getValue().getValue("actorName"));
        assertEquals("MEMBER_ADDED", params.getValue().getValue("action"));
        assertEquals("Added Alice", params.getValue().getValue("details"));
    }

    @Test
    void actingMemberOverloadRejectsCrossGroupActorWithoutInserting() {
        when(actingMemberService.resolve(9, 999))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid acting member"));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupHistoryService.record(9, new ActingMember(999, "Bob", "Europe/London"),
                        GroupHistoryAction.MEMBER_ADDED, null));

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

    @Test
    void actingMemberOverloadRequiresAnExistingCallerTransaction() throws Exception {
        Method method = GroupHistoryService.class.getMethod(
                "record", int.class, ActingMember.class, GroupHistoryAction.class, String.class);

        Transactional annotation = method.getAnnotation(Transactional.class);

        assertNotNull(annotation);
        assertEquals(Propagation.MANDATORY, annotation.propagation());
    }
}

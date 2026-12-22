package com.convoke.controllers;

import com.convoke.models.events.AddEventDateDTO;
import com.convoke.models.events.CastVoteDTO;
import com.convoke.models.events.ConfirmEventDateDTO;
import com.convoke.models.events.GetEventDTO;
import com.convoke.models.events.SaveEventDTO;
import com.convoke.models.events.SaveRsvpDTO;
import com.convoke.models.events.UpdateEventDTO;
import com.convoke.models.members.ActingMember;
import com.convoke.security.ActingMemberParam;
import com.convoke.security.GroupPrincipal;
import com.convoke.services.EventService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.List;

@Controller
public class EventController {

    private final EventService eventService;

    public EventController(EventService eventService) {
        this.eventService = eventService;
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}/events", method = RequestMethod.GET)
    public ResponseEntity<List<GetEventDTO>> list(
            @PathVariable("name") String name,
            @AuthenticationPrincipal GroupPrincipal principal) {
        eventService.assertGroupAccess(name, principal.getId());
        return ResponseEntity.ok(eventService.list(principal.getId()));
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}/events/{eventId}", method = RequestMethod.GET)
    public ResponseEntity<GetEventDTO> get(
            @PathVariable("name") String name,
            @PathVariable("eventId") int eventId,
            @AuthenticationPrincipal GroupPrincipal principal) {
        eventService.assertGroupAccess(name, principal.getId());
        return ResponseEntity.ok(eventService.get(principal.getId(), eventId));
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}/events", method = RequestMethod.POST)
    public ResponseEntity<GetEventDTO> create(
            @PathVariable("name") String name,
            @RequestBody SaveEventDTO body,
            @ActingMemberParam ActingMember actor,
            @AuthenticationPrincipal GroupPrincipal principal) {
        eventService.assertGroupAccess(name, principal.getId());
        GetEventDTO created = eventService.create(principal.getId(), actor, body);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}/events/{eventId}", method = RequestMethod.PUT)
    public ResponseEntity<GetEventDTO> update(
            @PathVariable("name") String name,
            @PathVariable("eventId") int eventId,
            @Valid @RequestBody UpdateEventDTO body,
            @ActingMemberParam ActingMember actor,
            @AuthenticationPrincipal GroupPrincipal principal) {
        eventService.assertGroupAccess(name, principal.getId());
        GetEventDTO updated = eventService.update(principal.getId(), actor, eventId, body);
        return ResponseEntity.ok(updated);
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}/events/{eventId}/dates", method = RequestMethod.POST)
    public ResponseEntity<GetEventDTO> addDate(
            @PathVariable("name") String name,
            @PathVariable("eventId") int eventId,
            @RequestBody AddEventDateDTO body,
            @ActingMemberParam ActingMember actor,
            @AuthenticationPrincipal GroupPrincipal principal) {
        eventService.assertGroupAccess(name, principal.getId());
        GetEventDTO updated = eventService.addDate(principal.getId(), eventId, actor, body);
        return ResponseEntity.status(HttpStatus.CREATED).body(updated);
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}/events/{eventId}/dates/{dateId}/vote",
            method = RequestMethod.PUT)
    public ResponseEntity<GetEventDTO> castVote(
            @PathVariable("name") String name,
            @PathVariable("eventId") int eventId,
            @PathVariable("dateId") int dateId,
            @RequestBody CastVoteDTO body,
            @ActingMemberParam ActingMember actor,
            @AuthenticationPrincipal GroupPrincipal principal) {
        eventService.assertGroupAccess(name, principal.getId());
        GetEventDTO updated = eventService.castVote(
                principal.getId(), eventId, dateId, actor, body);
        return ResponseEntity.ok(updated);
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}/events/{eventId}/rsvp",
            method = RequestMethod.PUT)
    public ResponseEntity<GetEventDTO> setRsvp(
            @PathVariable("name") String name,
            @PathVariable("eventId") int eventId,
            @Valid @RequestBody SaveRsvpDTO body,
            @ActingMemberParam ActingMember actor,
            @AuthenticationPrincipal GroupPrincipal principal) {
        eventService.assertGroupAccess(name, principal.getId());
        GetEventDTO updated = eventService.setRsvp(principal.getId(), eventId, actor, body);
        return ResponseEntity.ok(updated);
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}/events/{eventId}/confirm",
            method = RequestMethod.POST)
    public ResponseEntity<GetEventDTO> confirm(
            @PathVariable("name") String name,
            @PathVariable("eventId") int eventId,
            @RequestBody ConfirmEventDateDTO body,
            @ActingMemberParam ActingMember actor,
            @AuthenticationPrincipal GroupPrincipal principal) {
        eventService.assertGroupAccess(name, principal.getId());
        GetEventDTO updated = eventService.confirmDate(
                principal.getId(), eventId, body != null ? body.getDateId() : null, actor);
        return ResponseEntity.ok(updated);
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}/events/{eventId}/cancel",
            method = RequestMethod.POST)
    public ResponseEntity<GetEventDTO> cancel(
            @PathVariable("name") String name,
            @PathVariable("eventId") int eventId,
            @ActingMemberParam ActingMember actor,
            @AuthenticationPrincipal GroupPrincipal principal) {
        eventService.assertGroupAccess(name, principal.getId());
        GetEventDTO cancelled = eventService.cancel(principal.getId(), actor, eventId);
        return ResponseEntity.ok(cancelled);
    }
}

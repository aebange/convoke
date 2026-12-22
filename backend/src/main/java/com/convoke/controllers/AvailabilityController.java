package com.convoke.controllers;

import com.convoke.models.availability.GetAvailabilityDTO;
import com.convoke.models.availability.GetAvailabilitySummaryDTO;
import com.convoke.models.availability.SaveAvailabilityDTO;
import com.convoke.models.members.ActingMember;
import com.convoke.security.ActingMemberParam;
import com.convoke.security.GroupPrincipal;
import com.convoke.services.AvailabilityService;
import com.convoke.utilities.TimeZones;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.time.LocalDate;
import java.util.List;

@Controller
public class AvailabilityController {

    private final AvailabilityService availabilityService;

    public AvailabilityController(AvailabilityService availabilityService) {
        this.availabilityService = availabilityService;
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}/availability", method = RequestMethod.GET)
    public ResponseEntity<List<GetAvailabilityDTO>> list(
            @PathVariable("name") String name,
            @RequestParam(value = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(value = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(value = "viewerTimeZone", required = false) String viewerTimeZone,
            @AuthenticationPrincipal GroupPrincipal principal) {
        String validatedTimeZone = viewerTimeZone != null ? TimeZones.validate(viewerTimeZone) : null;
        AvailabilityService.DateRange range = AvailabilityService.resolveRange(from, to);
        availabilityService.assertGroupAccess(name, principal.getId());
        return ResponseEntity.ok(
                availabilityService.list(principal.getId(), range.from(), range.to(), validatedTimeZone));
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}/availability/summary", method = RequestMethod.GET)
    public ResponseEntity<GetAvailabilitySummaryDTO> summary(
            @PathVariable("name") String name,
            @RequestParam(value = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(value = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(value = "viewerTimeZone", required = false) String viewerTimeZone,
            @AuthenticationPrincipal GroupPrincipal principal) {
        String validatedTimeZone = viewerTimeZone != null ? TimeZones.validate(viewerTimeZone) : null;
        AvailabilityService.DateRange range = AvailabilityService.resolveRange(from, to);
        return ResponseEntity.ok(
                availabilityService.summary(name, principal.getId(), range.from(), range.to(), validatedTimeZone));
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}/members/{memberId}/availability",
            method = RequestMethod.POST)
    public ResponseEntity<GetAvailabilityDTO> create(
            @PathVariable("name") String name,
            @PathVariable("memberId") int memberId,
            @RequestBody SaveAvailabilityDTO body,
            @ActingMemberParam ActingMember actor,
            @AuthenticationPrincipal GroupPrincipal principal) {
        availabilityService.assertGroupAccess(name, principal.getId());
        GetAvailabilityDTO created = availabilityService.create(principal.getId(), memberId, body, actor);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}/members/{memberId}/availability/{entryId}",
            method = RequestMethod.PUT)
    public ResponseEntity<GetAvailabilityDTO> update(
            @PathVariable("name") String name,
            @PathVariable("memberId") int memberId,
            @PathVariable("entryId") int entryId,
            @RequestBody SaveAvailabilityDTO body,
            @ActingMemberParam ActingMember actor,
            @AuthenticationPrincipal GroupPrincipal principal) {
        availabilityService.assertGroupAccess(name, principal.getId());
        GetAvailabilityDTO updated = availabilityService.update(
                principal.getId(), memberId, entryId, body, actor);
        return ResponseEntity.ok(updated);
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}/members/{memberId}/availability/{entryId}",
            method = RequestMethod.DELETE)
    public ResponseEntity<Void> delete(
            @PathVariable("name") String name,
            @PathVariable("memberId") int memberId,
            @PathVariable("entryId") int entryId,
            @ActingMemberParam ActingMember actor,
            @AuthenticationPrincipal GroupPrincipal principal) {
        availabilityService.assertGroupAccess(name, principal.getId());
        availabilityService.delete(principal.getId(), memberId, entryId, actor);
        return ResponseEntity.noContent().build();
    }
}

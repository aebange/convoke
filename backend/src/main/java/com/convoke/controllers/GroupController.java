package com.convoke.controllers;

import com.convoke.models.LoginResponseDTO;
import com.convoke.models.groups.AdminActionDTO;
import com.convoke.models.groups.AdminCreateMemberDTO;
import com.convoke.models.groups.ChangeAdminPassphraseDTO;
import com.convoke.models.groups.ChangeGroupPasswordDTO;
import com.convoke.models.groups.CreateGroupDTO;
import com.convoke.models.groups.GetGroupDTO;
import com.convoke.models.groups.GetGroupDetailDTO;
import com.convoke.models.groups.GetGroupNameAvailabilityDTO;
import com.convoke.models.groups.RenameGroupDTO;
import com.convoke.models.members.CreateMemberDTO;
import com.convoke.models.members.GetMemberDTO;
import com.convoke.models.members.UpdateMemberTimeZoneDTO;
import com.convoke.models.members.ActingMember;
import com.convoke.security.ActingMemberParam;
import com.convoke.security.GroupPrincipal;
import com.convoke.security.JwtService;
import com.convoke.services.GroupService;
import com.convoke.services.GroupSession;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;

@Controller
public class GroupController {

    private final GroupService groupService;
    private final JwtService jwtService;

    public GroupController(GroupService groupService, JwtService jwtService) {
        this.groupService = groupService;
        this.jwtService = jwtService;
    }

    @RequestMapping(value = "/api/groups/create", method = RequestMethod.POST)
    public ResponseEntity<GetGroupDTO> createGroup(@RequestBody CreateGroupDTO createGroupDTO) throws Exception {
        GetGroupDTO created = groupService.createGroup(createGroupDTO);
        return ResponseEntity.status(201).body(created);
    }

    @RequestMapping(value = "/api/groups/check-name", method = RequestMethod.GET)
    public ResponseEntity<GetGroupNameAvailabilityDTO> checkGroupName(@RequestParam("name") String name) throws Exception {
        GetGroupNameAvailabilityDTO result = groupService.checkGroupName(name);
        return ResponseEntity.ok(result);
    }

    @RequestMapping(value = "/api/groups/{name}/admin/verify", method = RequestMethod.POST)
    public ResponseEntity<Void> verifyAdmin(@PathVariable("name") String name,
                                            @RequestBody AdminActionDTO adminActionDTO,
                                            @AuthenticationPrincipal GroupPrincipal principal) {
        groupService.verifyAdmin(name, principal.getId(), adminActionDTO);
        return ResponseEntity.noContent().build();
    }

    @RequestMapping(value = "/api/groups/{name}/admin/name", method = RequestMethod.PUT)
    public ResponseEntity<LoginResponseDTO> renameGroup(@PathVariable("name") String name,
                                                        @RequestBody RenameGroupDTO renameGroupDTO,
                                                        @AuthenticationPrincipal GroupPrincipal principal) {
        GroupSession renamed = groupService.renameGroup(name, principal.getId(), renameGroupDTO);
        return ResponseEntity.ok(freshSession(renamed));
    }

    @RequestMapping(value = "/api/groups/{name}/admin/password", method = RequestMethod.PUT)
    public ResponseEntity<LoginResponseDTO> changeGroupPassword(@PathVariable("name") String name,
                                                                @RequestBody ChangeGroupPasswordDTO changeGroupPasswordDTO,
                                                                @AuthenticationPrincipal GroupPrincipal principal) {
        GroupSession changed = groupService.changeGroupPassword(name, principal.getId(), changeGroupPasswordDTO);
        return ResponseEntity.ok(freshSession(changed));
    }

    @RequestMapping(value = "/api/groups/{name}/admin/passphrase", method = RequestMethod.PUT)
    public ResponseEntity<LoginResponseDTO> changeAdminPassphrase(@PathVariable("name") String name,
                                                                  @RequestBody ChangeAdminPassphraseDTO changeAdminPassphraseDTO,
                                                                  @AuthenticationPrincipal GroupPrincipal principal) {
        GroupSession changed = groupService.changeAdminPassphrase(name, principal.getId(), changeAdminPassphraseDTO);
        return ResponseEntity.ok(freshSession(changed));
    }

    @RequestMapping(value = "/api/groups/{name}/admin/members", method = RequestMethod.POST)
    public ResponseEntity<GetMemberDTO> addMemberAsAdmin(@PathVariable("name") String name,
                                                         @RequestBody AdminCreateMemberDTO adminCreateMemberDTO,
                                                         @AuthenticationPrincipal GroupPrincipal principal) {
        GetMemberDTO created = groupService.addMemberAsAdmin(name, principal.getId(), adminCreateMemberDTO);
        return ResponseEntity.status(201).body(created);
    }

    @RequestMapping(value = "/api/groups/{name}/admin/members/{memberId}", method = RequestMethod.DELETE)
    public ResponseEntity<Void> removeMemberAsAdmin(@PathVariable("name") String name,
                                                    @PathVariable("memberId") int memberId,
                                                    @RequestBody AdminActionDTO adminActionDTO,
                                                    @AuthenticationPrincipal GroupPrincipal principal) {
        groupService.removeMemberAsAdmin(name, principal.getId(), memberId, adminActionDTO);
        return ResponseEntity.noContent().build();
    }

    @RequestMapping(value = "/api/groups/{name}/admin", method = RequestMethod.DELETE)
    public ResponseEntity<Void> deleteGroupAsAdmin(@PathVariable("name") String name,
                                                   @RequestBody AdminActionDTO adminActionDTO,
                                                   @AuthenticationPrincipal GroupPrincipal principal) {
        groupService.deleteGroupAsAdmin(name, principal.getId(), adminActionDTO);
        return ResponseEntity.noContent().build();
    }

    @RequestMapping(value = "/api/groups/{name}/members", method = RequestMethod.POST)
    public ResponseEntity<GetMemberDTO> addMember(@PathVariable("name") String name,
                                                  @RequestBody CreateMemberDTO createMemberDTO,
                                                  @AuthenticationPrincipal GroupPrincipal principal) throws Exception {
        GetMemberDTO created = groupService.addMember(name, principal.getId(), createMemberDTO);
        return ResponseEntity.status(201).body(created);
    }

    @RequestMapping(value = "/api/groups/{name}/members/{memberId}/timezone", method = RequestMethod.PUT)
    public ResponseEntity<GetMemberDTO> updateMemberTimeZone(
            @PathVariable("name") String name,
            @PathVariable("memberId") int memberId,
            @RequestBody UpdateMemberTimeZoneDTO updateMemberTimeZoneDTO,
            @ActingMemberParam ActingMember actor,
            @AuthenticationPrincipal GroupPrincipal principal) {
        GetMemberDTO updated = groupService.updateMemberTimeZone(
                name, principal.getId(), memberId, updateMemberTimeZoneDTO, actor);
        return ResponseEntity.ok(updated);
    }

    @ResponseBody
    @RequestMapping(value = "/api/groups/{name}", method = RequestMethod.GET)
    public ResponseEntity<GetGroupDetailDTO> getGroup(@PathVariable("name") String name,
                                                      @AuthenticationPrincipal GroupPrincipal principal) throws Exception {
        GetGroupDetailDTO group = groupService.getGroup(name, principal.getId());
        return ResponseEntity.ok(group);
    }

    private LoginResponseDTO freshSession(GroupSession session) {
        LoginResponseDTO response = new LoginResponseDTO();
        response.setToken(jwtService.issue(session.id(), session.name(), session.sessionVersion()));
        response.setGroupId(session.id());
        response.setGroupName(session.name());
        return response;
    }
}

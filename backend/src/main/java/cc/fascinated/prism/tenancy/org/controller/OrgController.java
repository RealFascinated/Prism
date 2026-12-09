package cc.fascinated.prism.tenancy.org.controller;

import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.SessionRequired;
import cc.fascinated.prism.tenancy.org.dto.CreateOrgRequest;
import cc.fascinated.prism.tenancy.org.dto.OrgMemberResponse;
import cc.fascinated.prism.tenancy.org.dto.OrgResponse;
import cc.fascinated.prism.tenancy.org.dto.UpdateMemberRoleRequest;
import cc.fascinated.prism.tenancy.org.dto.UpdateOrgRequest;
import cc.fascinated.prism.tenancy.org.service.OrgService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orgs")
public class OrgController {

	private final OrgService orgService;

	public OrgController(OrgService orgService) {
		this.orgService = orgService;
	}

	@Operation(summary = "Create an organisation")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "201", description = "Created; you are its owner")
	@ApiResponse(responseCode = "409")
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public OrgResponse create(@CurrentUser AuthenticatedUser currentUser, @Valid @RequestBody CreateOrgRequest request) {
		return orgService.createOrg(currentUser.id(), request.name(), request.slug());
	}

	@Operation(summary = "List my organisations")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "Organisations you belong to, with your role")
	@GetMapping
	public List<OrgResponse> list(@CurrentUser AuthenticatedUser currentUser) {
		return orgService.listOrgs(currentUser.id());
	}

	@Operation(summary = "Get an organisation")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The organisation, with your role")
	@ApiResponse(responseCode = "404")
	@GetMapping("/{orgId}")
	public OrgResponse get(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID orgId) {
		return orgService.getOrg(currentUser.id(), orgId);
	}

	@Operation(summary = "Update an organisation")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "200", description = "The updated organisation")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@PatchMapping("/{orgId}")
	public OrgResponse update(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID orgId,
		@Valid @RequestBody UpdateOrgRequest request) {
		return orgService.updateOrg(currentUser.id(), orgId, request.name(), request.slug());
	}

	@Operation(summary = "Delete an organisation", description = "Deletes the organisation, its projects and all their events. Completes asynchronously")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "202", description = "Deletion started")
	@ApiResponse(responseCode = "404")
	@DeleteMapping("/{orgId}")
	@ResponseStatus(HttpStatus.ACCEPTED)
	public void delete(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID orgId) {
		orgService.deleteOrg(currentUser.id(), orgId);
	}

	@Operation(summary = "List members")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The organisation's members")
	@ApiResponse(responseCode = "404")
	@GetMapping("/{orgId}/members")
	public List<OrgMemberResponse> members(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID orgId) {
		return orgService.listMembers(currentUser.id(), orgId);
	}

	@Operation(summary = "Change a member's role")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "200", description = "The updated member")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@PatchMapping("/{orgId}/members/{userId}")
	public OrgMemberResponse changeRole(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID orgId,
		@PathVariable UUID userId, @Valid @RequestBody UpdateMemberRoleRequest request) {
		return orgService.changeMemberRole(currentUser.id(), orgId, userId, request.role());
	}

	@Operation(summary = "Remove a member or leave")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "204", description = "Removed")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@DeleteMapping("/{orgId}/members/{userId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void removeMember(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID orgId,
		@PathVariable UUID userId) {
		orgService.removeMember(currentUser.id(), orgId, userId);
	}
}

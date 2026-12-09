package cc.fascinated.prism.identity.invite.controller;

import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.SessionRequired;
import cc.fascinated.prism.identity.invite.dto.CreateInviteRequest;
import cc.fascinated.prism.identity.invite.dto.InviteResponse;
import cc.fascinated.prism.identity.invite.service.InviteService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orgs/{orgId}/invites")
public class InviteController {

	private final InviteService inviteService;

	public InviteController(InviteService inviteService) {
		this.inviteService = inviteService;
	}

	@Operation(summary = "Invite someone by email")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "201", description = "Invite created and emailed")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "403")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public InviteResponse create(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID orgId,
		@Valid @RequestBody CreateInviteRequest request) {
		return inviteService.createInvite(currentUser.id(), orgId, request.email(), request.orgRole(),
			request.projectGrants());
	}

	@Operation(summary = "List pending invites")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "Invites not yet accepted or revoked, newest first")
	@ApiResponse(responseCode = "403")
	@ApiResponse(responseCode = "404")
	@GetMapping
	public List<InviteResponse> list(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID orgId) {
		return inviteService.listInvites(currentUser.id(), orgId);
	}

	@Operation(summary = "Resend an invite", description = "Sends a new link and restarts the expiry; the old link stops working")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "200", description = "The invite with its new expiry")
	@ApiResponse(responseCode = "403")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@PostMapping("/{inviteId}/resend")
	public InviteResponse resend(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID orgId,
		@PathVariable UUID inviteId) {
		return inviteService.resendInvite(currentUser.id(), orgId, inviteId);
	}

	@Operation(summary = "Revoke an invite")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "204", description = "Revoked")
	@ApiResponse(responseCode = "403")
	@ApiResponse(responseCode = "404")
	@DeleteMapping("/{inviteId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void revoke(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID orgId,
		@PathVariable UUID inviteId) {
		inviteService.revokeInvite(currentUser.id(), orgId, inviteId);
	}
}

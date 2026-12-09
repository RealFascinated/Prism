package cc.fascinated.prism.identity.invite.controller;

import cc.fascinated.prism.identity.auth.dto.UserResponse;
import cc.fascinated.prism.identity.auth.service.SessionManager;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.identity.invite.dto.AcceptInviteRequest;
import cc.fascinated.prism.identity.invite.dto.AcceptedInviteResponse;
import cc.fascinated.prism.identity.invite.dto.InvitePreviewResponse;
import cc.fascinated.prism.identity.invite.service.InviteService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth/accept-invite")
public class AcceptInviteController {

	private final InviteService inviteService;
	private final SessionManager sessionManager;

	public AcceptInviteController(InviteService inviteService, SessionManager sessionManager) {
		this.inviteService = inviteService;
		this.sessionManager = sessionManager;
	}

	@Operation(summary = "Look up an invite")
	@ApiResponse(responseCode = "200", description = "What the invite is for")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "410")
	@GetMapping
	public InvitePreviewResponse preview(@Parameter(description = "The token from the invite link")
		@RequestParam @NotBlank @Size(max = 128) String token) {
		return inviteService.preview(token);
	}

	@Operation(summary = "Accept an invite",
		description = "A new address gets an account and is signed in. An address with an account must already be signed in as it")
	@CsrfHeader
	@ApiResponse(responseCode = "200", description = "Joined the organisation")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "401")
	@ApiResponse(responseCode = "403")
	@ApiResponse(responseCode = "409")
	@ApiResponse(responseCode = "410")
	@PostMapping
	public AcceptedInviteResponse accept(@CurrentUser AuthenticatedUser currentUser,
		@Valid @RequestBody AcceptInviteRequest request, HttpServletRequest servletRequest,
		HttpServletResponse servletResponse) {
		InviteService.Acceptance acceptance = inviteService.accept(request.token(), request.name(),
			request.password(), currentUser == null ? null : currentUser.id());
		if (acceptance.accountCreated()) {
			sessionManager.start(acceptance.user(), servletRequest, servletResponse);
		}
		return new AcceptedInviteResponse(acceptance.orgId(), UserResponse.of(acceptance.user()));
	}
}

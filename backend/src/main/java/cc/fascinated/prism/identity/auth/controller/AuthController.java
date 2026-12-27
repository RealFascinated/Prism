package cc.fascinated.prism.identity.auth.controller;

import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditTargetType;
import cc.fascinated.prism.platform.audit.service.AuditService;
import cc.fascinated.prism.identity.auth.dto.LoginRequest;
import cc.fascinated.prism.identity.auth.dto.twofactor.TwoFactorChallengeResponse;
import cc.fascinated.prism.identity.auth.dto.twofactor.TwoFactorLoginRequest;
import cc.fascinated.prism.identity.auth.dto.UserResponse;
import cc.fascinated.prism.identity.auth.service.AuthService;
import cc.fascinated.prism.identity.auth.service.SessionManager;
import cc.fascinated.prism.identity.auth.service.twofactor.TwoFactorService;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.identity.user.UserRow;
import cc.fascinated.prism.identity.user.UserService;
import cc.fascinated.prism.common.web.ip.ClientIpResolver;
import cc.fascinated.prism.common.web.CsrfHeader;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

	private final AuthService authService;
	private final SessionManager sessionManager;
	private final TwoFactorService twoFactorService;
	private final UserService userService;
	private final ClientIpResolver clientIpResolver;
	private final AuditService auditService;

	public AuthController(AuthService authService, SessionManager sessionManager,
		TwoFactorService twoFactorService, UserService userService, ClientIpResolver clientIpResolver,
		AuditService auditService) {
		this.twoFactorService = twoFactorService;
		this.authService = authService;
		this.sessionManager = sessionManager;
		this.userService = userService;
		this.clientIpResolver = clientIpResolver;
		this.auditService = auditService;
	}

	@Operation(summary = "Log in", description = "Fails with 403 until the email is verified. When the account has "
		+ "two-factor authentication on, no session starts: finish with /auth/login/2fa.")
	@CsrfHeader
	@ApiResponse(responseCode = "200", description = "Signed in, or a second step is needed",
		content = @Content(mediaType = "application/json", schema = @Schema(oneOf = {UserResponse.class, TwoFactorChallengeResponse.class})))
	@ApiResponse(responseCode = "401")
	@ApiResponse(responseCode = "429",
		headers = @Header(name = "Retry-After", description = "Seconds to wait before trying again"))
	@PostMapping("/login")
	public Object login(@Valid @RequestBody LoginRequest request, HttpServletRequest servletRequest,
		HttpServletResponse servletResponse) {
		UserRow user = authService.authenticate(request.email(), request.password(), clientIpResolver.resolve(servletRequest));
		if (user.isTwoFactorEnabled()) {
			return twoFactorService.issueChallenge(user);
		}
		sessionManager.start(user, servletRequest, servletResponse);
		recordLogin(user, "password");
		return UserResponse.of(user);
	}

	@Operation(summary = "Finish logging in with a second factor")
	@CsrfHeader
	@ApiResponse(responseCode = "200", description = "Signed in")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "401")
	@ApiResponse(responseCode = "429",
		headers = @Header(name = "Retry-After", description = "Seconds to wait before trying again"))
	@PostMapping("/login/2fa")
	public UserResponse loginWithTwoFactor(@Valid @RequestBody TwoFactorLoginRequest request,
		HttpServletRequest servletRequest, HttpServletResponse servletResponse) {
		UserRow user = twoFactorService.completeLogin(request.challengeToken(), request.code(),
			request.recoveryCode(), clientIpResolver.resolve(servletRequest));
		sessionManager.start(user, servletRequest, servletResponse);
		recordLogin(user, "two_factor");
		return UserResponse.of(user);
	}

	@Operation(summary = "Log out")
	@CsrfHeader
	@ApiResponse(responseCode = "204", description = "Signed out")
	@PostMapping("/logout")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void logout(HttpServletRequest servletRequest, HttpServletResponse servletResponse) {
		sessionManager.end(servletRequest, servletResponse);
	}

	private void recordLogin(UserRow user, String method) {
		auditService.record(AuditEvent.of(AuditAction.USER_LOGIN).actor(user.getId(), user.getEmail())
			.target(AuditTargetType.USER, user.getId()).detail(AuditDetailKey.METHOD, method));
	}

	@Operation(summary = "Get the signed-in user")
	@ApiResponse(responseCode = "200", description = "The signed-in user")
	@ApiResponse(responseCode = "401")
	@GetMapping("/me")
	public UserResponse me(@CurrentUser AuthenticatedUser currentUser, HttpServletRequest servletRequest,
		HttpServletResponse servletResponse) {
		return userService.findActiveById(currentUser.id()).map(UserResponse::of).orElseThrow(() -> {
			sessionManager.end(servletRequest, servletResponse);
			return new ApiException(HttpStatus.UNAUTHORIZED, "unauthenticated", "Sign in to continue");
		});
	}
}

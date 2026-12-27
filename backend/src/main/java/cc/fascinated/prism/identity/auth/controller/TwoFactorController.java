package cc.fascinated.prism.identity.auth.controller;

import cc.fascinated.prism.identity.auth.dto.twofactor.DisableTwoFactorRequest;
import cc.fascinated.prism.identity.auth.dto.twofactor.EnableTwoFactorRequest;
import cc.fascinated.prism.identity.auth.dto.twofactor.RecoveryCodesResponse;
import cc.fascinated.prism.identity.auth.dto.twofactor.RegenerateRecoveryCodesRequest;
import cc.fascinated.prism.identity.auth.dto.twofactor.TwoFactorSetupResponse;
import cc.fascinated.prism.identity.auth.dto.twofactor.TwoFactorStatusResponse;
import cc.fascinated.prism.identity.auth.service.twofactor.TwoFactorService;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.ip.ClientIpResolver;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.SessionRequired;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth/2fa")
public class TwoFactorController {

	private final TwoFactorService twoFactorService;
	private final ClientIpResolver clientIpResolver;

	public TwoFactorController(TwoFactorService twoFactorService, ClientIpResolver clientIpResolver) {
		this.twoFactorService = twoFactorService;
		this.clientIpResolver = clientIpResolver;
	}

	@Operation(summary = "Get the two-factor status")
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@GetMapping
	public TwoFactorStatusResponse status(@CurrentUser AuthenticatedUser currentUser) {
		return twoFactorService.status(currentUser.id());
	}

	@Operation(summary = "Start two-factor setup",
		description = "Returns a new secret. It stays inactive until confirmed with /auth/2fa/enable.")
	@CsrfHeader
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "409")
	@PostMapping("/setup")
	public TwoFactorSetupResponse setup(@CurrentUser AuthenticatedUser currentUser) {
		return twoFactorService.setup(currentUser.id());
	}

	@Operation(summary = "Turn on two-factor authentication",
		description = "Other devices are signed out. The recovery codes are shown only once.")
	@CsrfHeader
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "409")
	@ApiResponse(responseCode = "429", headers = @Header(name = "Retry-After"))
	@PostMapping("/enable")
	public RecoveryCodesResponse enable(@CurrentUser AuthenticatedUser currentUser,
		@Valid @RequestBody EnableTwoFactorRequest request, HttpServletRequest servletRequest) {
		return twoFactorService.enable(currentUser.id(), request.code(), servletRequest.getSession().getId(),
			clientIpResolver.resolve(servletRequest));
	}

	@Operation(summary = "Turn off two-factor authentication",
		description = "Send the password and either code or recoveryCode. Other devices are signed out.")
	@CsrfHeader
	@SessionRequired
	@ApiResponse(responseCode = "204")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "409")
	@ApiResponse(responseCode = "429", headers = @Header(name = "Retry-After"))
	@PostMapping("/disable")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void disable(@CurrentUser AuthenticatedUser currentUser, @Valid @RequestBody DisableTwoFactorRequest request,
		HttpServletRequest servletRequest) {
		twoFactorService.disable(currentUser.id(), request.password(), request.code(), request.recoveryCode(),
			servletRequest.getSession().getId(), clientIpResolver.resolve(servletRequest));
	}

	@Operation(summary = "Get new recovery codes",
		description = "The old codes stop working. The new ones are shown only once.")
	@CsrfHeader
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "409")
	@ApiResponse(responseCode = "429", headers = @Header(name = "Retry-After"))
	@PostMapping("/recovery-codes/regenerate")
	public RecoveryCodesResponse regenerateRecoveryCodes(@CurrentUser AuthenticatedUser currentUser,
		@Valid @RequestBody RegenerateRecoveryCodesRequest request, HttpServletRequest servletRequest) {
		return twoFactorService.regenerateRecoveryCodes(currentUser.id(), request.password(), request.code(),
			clientIpResolver.resolve(servletRequest));
	}
}

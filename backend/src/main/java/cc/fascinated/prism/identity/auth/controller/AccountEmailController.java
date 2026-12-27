package cc.fascinated.prism.identity.auth.controller;

import cc.fascinated.prism.identity.auth.dto.account.EmailRequest;
import cc.fascinated.prism.identity.auth.dto.account.ResetPasswordRequest;
import cc.fascinated.prism.identity.auth.dto.account.TokenRequest;
import cc.fascinated.prism.identity.auth.service.AccountEmailService;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.ip.ClientIpResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AccountEmailController {

	private final AccountEmailService accountEmailService;
	private final ClientIpResolver clientIpResolver;

	public AccountEmailController(AccountEmailService accountEmailService, ClientIpResolver clientIpResolver) {
		this.accountEmailService = accountEmailService;
		this.clientIpResolver = clientIpResolver;
	}

	@Operation(summary = "Resend the verification email")
	@CsrfHeader
	@ApiResponse(responseCode = "202", description = "If the address needs verifying, an email is on its way")
	@ApiResponse(responseCode = "429",
		headers = @Header(name = "Retry-After", description = "Seconds to wait before trying again"))
	@PostMapping("/resend-verification")
	@ResponseStatus(HttpStatus.ACCEPTED)
	public void resendVerification(@Valid @RequestBody EmailRequest request, HttpServletRequest servletRequest) {
		accountEmailService.requestVerification(request.email(), clientIpResolver.resolve(servletRequest));
	}

	@Operation(summary = "Verify an email address")
	@CsrfHeader
	@ApiResponse(responseCode = "204", description = "Email verified")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "410")
	@PostMapping("/verify-email")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void verifyEmail(@Valid @RequestBody TokenRequest request) {
		accountEmailService.verifyEmail(request.token());
	}

	@Operation(summary = "Email a password reset link")
	@CsrfHeader
	@ApiResponse(responseCode = "202", description = "If the account exists, an email is on its way")
	@ApiResponse(responseCode = "429",
		headers = @Header(name = "Retry-After", description = "Seconds to wait before trying again"))
	@PostMapping("/forgot-password")
	@ResponseStatus(HttpStatus.ACCEPTED)
	public void forgotPassword(@Valid @RequestBody EmailRequest request, HttpServletRequest servletRequest) {
		accountEmailService.requestPasswordReset(request.email(), clientIpResolver.resolve(servletRequest));
	}

	@Operation(summary = "Set a new password")
	@CsrfHeader
	@ApiResponse(responseCode = "204", description = "Password changed and all sessions ended")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "410")
	@PostMapping("/reset-password")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
		accountEmailService.resetPassword(request.token(), request.newPassword());
	}
}

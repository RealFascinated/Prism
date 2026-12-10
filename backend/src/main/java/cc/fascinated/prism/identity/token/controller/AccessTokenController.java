package cc.fascinated.prism.identity.token.controller;

import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.SessionRequired;
import cc.fascinated.prism.identity.token.dto.AccessTokenResponse;
import cc.fascinated.prism.identity.token.dto.CreateAccessTokenRequest;
import cc.fascinated.prism.identity.token.dto.CreatedAccessTokenResponse;
import cc.fascinated.prism.identity.token.service.AccessTokenService;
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
@RequestMapping("/api/v1/user/access-tokens")
public class AccessTokenController {

	private final AccessTokenService accessTokenService;

	public AccessTokenController(AccessTokenService accessTokenService) {
		this.accessTokenService = accessTokenService;
	}

	@Operation(summary = "Create an access token")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "201", description = "The new token, including the full token value")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public CreatedAccessTokenResponse createAccessToken(@CurrentUser AuthenticatedUser currentUser,
		@Valid @RequestBody CreateAccessTokenRequest request) {
		return accessTokenService.create(currentUser.id(), request.name(), request.scopes(), request.projectIds(),
			request.expiresInDays());
	}

	@Operation(summary = "List access tokens")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "Your tokens, newest first")
	@GetMapping
	public List<AccessTokenResponse> listAccessTokens(@CurrentUser AuthenticatedUser currentUser) {
		return accessTokenService.list(currentUser.id());
	}

	@Operation(summary = "Revoke an access token")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "204", description = "Revoked")
	@ApiResponse(responseCode = "404")
	@DeleteMapping("/{tokenId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void revokeAccessToken(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID tokenId) {
		accessTokenService.revoke(currentUser.id(), tokenId);
	}
}

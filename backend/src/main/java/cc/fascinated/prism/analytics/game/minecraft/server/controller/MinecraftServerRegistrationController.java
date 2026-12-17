package cc.fascinated.prism.analytics.game.minecraft.server.controller;

import cc.fascinated.prism.analytics.game.minecraft.MinecraftProjects;
import cc.fascinated.prism.analytics.game.minecraft.server.dto.MinecraftServerRequest;
import cc.fascinated.prism.analytics.game.minecraft.server.dto.MinecraftServerResponse;
import cc.fascinated.prism.analytics.game.minecraft.server.service.MinecraftServerService;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.validation.UuidFormats;
import cc.fascinated.prism.common.web.ApiPaths;
import cc.fascinated.prism.common.web.BearerTokens;
import cc.fascinated.prism.identity.apikey.model.ApiKeyPrincipal;
import cc.fascinated.prism.identity.apikey.service.ApiKeyAuthenticator;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * The machine route a game server registers itself on. It authenticates its secret key itself, so it needs no session
 * and no CSRF token, and the project comes from the key.
 */
@RestController
public class MinecraftServerRegistrationController {

	private final ApiKeyAuthenticator apiKeyAuthenticator;
	private final MinecraftServerService serverService;

	public MinecraftServerRegistrationController(ApiKeyAuthenticator apiKeyAuthenticator,
		MinecraftServerService serverService) {
		this.apiKeyAuthenticator = apiKeyAuthenticator;
		this.serverService = serverService;
	}

	/**
	 * Registers the server named in the path, or refreshes its registration.
	 *
	 * @param authorization the {@code Authorization} header carrying the secret key
	 * @param serverId the server's stable UUIDv7
	 * @param request the registration
	 * @return the server after the write
	 * @throws ApiException 400 {@code invalid_server_id}, 401 {@code invalid_key} for a missing, unknown, revoked or
	 *                      public key, 403 {@code project_archived}
	 */
	@Operation(summary = "Register a server",
		description = "Send with the server's secret key as a bearer token. Call at startup, after a reload, after a name change "
			+ "and about every five minutes.",
		security = @SecurityRequirement(name = "apiKey"))
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "401")
	@ApiResponse(responseCode = "403")
	@ApiResponse(responseCode = "409")
	@PutMapping(ApiPaths.SERVER_REGISTRATION)
	public MinecraftServerResponse register(@RequestHeader(value = "Authorization", required = false) String authorization,
		@PathVariable String serverId, @Valid @RequestBody MinecraftServerRequest request) {
		if (!UuidFormats.isV7(serverId)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_server_id", "The server ID must be a UUIDv7");
		}
		// A public key has no origin here, so the authenticator refuses it: only secret keys register servers.
		ApiKeyPrincipal principal = apiKeyAuthenticator.authenticate(BearerTokens.of(authorization), false, null);
		MinecraftProjects.require(principal.projectType());
		return serverService.register(principal.projectId(), UUID.fromString(serverId), request);
	}
}

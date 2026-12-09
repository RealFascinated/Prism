package cc.fascinated.prism.identity.apikey.controller;

import cc.fascinated.prism.identity.apikey.dto.ApiKeyResponse;
import cc.fascinated.prism.identity.apikey.dto.CreateApiKeyRequest;
import cc.fascinated.prism.identity.apikey.dto.CreatedApiKeyResponse;
import cc.fascinated.prism.identity.apikey.service.ApiKeyService;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.SessionRequired;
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
@RequestMapping("/api/v1/projects/{projectId}/api-keys")
public class ApiKeyController {

	private final ApiKeyService apiKeyService;

	public ApiKeyController(ApiKeyService apiKeyService) {
		this.apiKeyService = apiKeyService;
	}

	@Operation(summary = "Create an API key")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "201", description = "The new key, including the full key value")
	@ApiResponse(responseCode = "400", description = "Origins missing for a public key or given for a secret key")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public CreatedApiKeyResponse create(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Valid @RequestBody CreateApiKeyRequest request) {
		return apiKeyService.createKey(currentUser.id(), projectId, request.name(), request.kind(),
			request.allowedOrigins());
	}

	@Operation(summary = "List API keys")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The project's keys, newest first")
	@ApiResponse(responseCode = "404")
	@GetMapping
	public List<ApiKeyResponse> list(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId) {
		return apiKeyService.listKeys(currentUser.id(), projectId);
	}

	@Operation(summary = "Revoke an API key")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "204", description = "Revoked")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@DeleteMapping("/{keyId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void revoke(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID keyId) {
		apiKeyService.revokeKey(currentUser.id(), projectId, keyId);
	}
}

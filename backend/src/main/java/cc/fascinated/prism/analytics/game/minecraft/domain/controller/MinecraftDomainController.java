package cc.fascinated.prism.analytics.game.minecraft.domain.controller;

import cc.fascinated.prism.analytics.game.minecraft.domain.dto.MinecraftDomainRequest;
import cc.fascinated.prism.analytics.game.minecraft.domain.dto.MinecraftDomainResponse;
import cc.fascinated.prism.analytics.game.minecraft.domain.dto.MinecraftDomainUpdateRequest;
import cc.fascinated.prism.analytics.game.minecraft.domain.service.MinecraftDomainService;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.SessionRequired;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Domain labels of a Minecraft project. Reads need view access; writes need settings access and a live project.
 */
@RestController
@RequestMapping("/api/v1/projects/{projectId}/minecraft/domains")
public class MinecraftDomainController {

	private final MinecraftDomainService domainService;

	public MinecraftDomainController(MinecraftDomainService domainService) {
		this.domainService = domainService;
	}

	/**
	 * Lists the project's domain labels.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @return the labels, in host order
	 */
	@Operation(summary = "List domain labels")
	@ApiResponse(responseCode = "404")
	@SessionRequired
	@GetMapping
	public List<MinecraftDomainResponse> list(@CurrentUser AuthenticatedUser currentUser,
		@PathVariable UUID projectId) {
		return domainService.list(currentUser.id(), projectId);
	}

	/**
	 * Reads one domain label.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param domainId the label's ID
	 * @return the label
	 */
	@Operation(summary = "Get a domain label")
	@ApiResponse(responseCode = "404")
	@SessionRequired
	@GetMapping("/{domainId}")
	public MinecraftDomainResponse get(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID domainId) {
		return domainService.get(currentUser.id(), projectId, domainId);
	}

	/**
	 * Adds a label for a host.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param request the host and label
	 * @return the new label
	 */
	@Operation(summary = "Add a domain label")
	@ApiResponse(responseCode = "201")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "409")
	@SessionRequired
	@CsrfHeader
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public MinecraftDomainResponse create(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Valid @RequestBody MinecraftDomainRequest request) {
		return domainService.create(currentUser.id(), projectId, request);
	}

	/**
	 * Changes a label's display name and notes.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param domainId the label's ID
	 * @param request the revision read and the new name and notes
	 * @return the label after the change
	 */
	@Operation(summary = "Update a domain label")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@SessionRequired
	@CsrfHeader
	@PutMapping("/{domainId}")
	public MinecraftDomainResponse update(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID domainId, @Valid @RequestBody MinecraftDomainUpdateRequest request) {
		return domainService.update(currentUser.id(), projectId, domainId, request);
	}

	/**
	 * Removes a domain label. The host's counted facts are kept.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param domainId the label's ID
	 * @param expectedRevision the revision the label had when it was read
	 */
	@Operation(summary = "Remove a domain label")
	@ApiResponse(responseCode = "204")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@SessionRequired
	@CsrfHeader
	@DeleteMapping("/{domainId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void delete(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID domainId,
		@Parameter(description = "The revision the label had when it was read") @RequestParam long expectedRevision) {
		domainService.delete(currentUser.id(), projectId, domainId, expectedRevision);
	}
}

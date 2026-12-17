package cc.fascinated.prism.analytics.game.minecraft.vote.controller;

import cc.fascinated.prism.analytics.game.minecraft.vote.dto.MinecraftVoteSiteRequest;
import cc.fascinated.prism.analytics.game.minecraft.vote.dto.MinecraftVoteSiteResponse;
import cc.fascinated.prism.analytics.game.minecraft.vote.dto.MinecraftVoteSiteUpdateRequest;
import cc.fascinated.prism.analytics.game.minecraft.vote.service.MinecraftVoteSiteService;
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
 * The vote sites of a Minecraft project. Reads need view access; writes need settings access and a live project.
 */
@RestController
@RequestMapping("/api/v1/projects/{projectId}/minecraft/vote-sites")
public class MinecraftVoteSiteController {

	private final MinecraftVoteSiteService voteSiteService;

	public MinecraftVoteSiteController(MinecraftVoteSiteService voteSiteService) {
		this.voteSiteService = voteSiteService;
	}

	/**
	 * Lists the project's vote sites.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @return the vote sites, by name
	 */
	@Operation(summary = "List vote sites")
	@ApiResponse(responseCode = "404")
	@SessionRequired
	@GetMapping
	public List<MinecraftVoteSiteResponse> list(@CurrentUser AuthenticatedUser currentUser,
		@PathVariable UUID projectId) {
		return voteSiteService.list(currentUser.id(), projectId);
	}

	/**
	 * Reads one vote site.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param siteId the site's ID
	 * @return the vote site
	 */
	@Operation(summary = "Get a vote site")
	@ApiResponse(responseCode = "404")
	@SessionRequired
	@GetMapping("/{siteId}")
	public MinecraftVoteSiteResponse get(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID siteId) {
		return voteSiteService.get(currentUser.id(), projectId, siteId);
	}

	/**
	 * Adds a vote site.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param request the site name, label, reporter and enabled flag
	 * @return the new vote site
	 */
	@Operation(summary = "Add a vote site")
	@ApiResponse(responseCode = "201")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "409")
	@SessionRequired
	@CsrfHeader
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public MinecraftVoteSiteResponse create(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Valid @RequestBody MinecraftVoteSiteRequest request) {
		return voteSiteService.create(currentUser.id(), projectId, request);
	}

	/**
	 * Changes a vote site's label, reporter and enabled flag.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param siteId the site's ID
	 * @param request the revision read, label, reporter and enabled flag
	 * @return the vote site after the change
	 */
	@Operation(summary = "Update a vote site")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@SessionRequired
	@CsrfHeader
	@PutMapping("/{siteId}")
	public MinecraftVoteSiteResponse update(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID siteId, @Valid @RequestBody MinecraftVoteSiteUpdateRequest request) {
		return voteSiteService.update(currentUser.id(), projectId, siteId, request);
	}

	/**
	 * Removes a vote site. Its votes stop being accepted; votes already stored are kept.
	 *
	 * @param currentUser the caller
	 * @param projectId the project
	 * @param siteId the site's ID
	 * @param expectedRevision the revision the site had when it was read
	 */
	@Operation(summary = "Remove a vote site")
	@ApiResponse(responseCode = "204")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@SessionRequired
	@CsrfHeader
	@DeleteMapping("/{siteId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void delete(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID siteId,
		@Parameter(description = "The revision the site had when it was read") @RequestParam long expectedRevision) {
		voteSiteService.delete(currentUser.id(), projectId, siteId, expectedRevision);
	}
}

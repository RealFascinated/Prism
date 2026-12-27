package cc.fascinated.prism.analytics.actor.controller;

import cc.fascinated.prism.analytics.actor.dto.ActorProfileResponse;
import cc.fascinated.prism.analytics.actor.dto.PlayerSearchResult;
import cc.fascinated.prism.analytics.actor.service.ActorProfileService;
import cc.fascinated.prism.analytics.query.dto.activity.PlayerActivityResponse;
import cc.fascinated.prism.analytics.query.service.actor.PlayerActivityService;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.SessionRequired;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/actors")
public class ActorProfileController {

	private final ActorProfileService actorProfileService;
	private final PlayerActivityService playerActivityService;

	public ActorProfileController(ActorProfileService actorProfileService, PlayerActivityService playerActivityService) {
		this.playerActivityService = playerActivityService;
		this.actorProfileService = actorProfileService;
	}

	@Operation(summary = "Search players by name or UUID", description = "Returns up to 20 matches, with exact matches first.")
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@GetMapping("/players")
	public List<PlayerSearchResult> searchPlayers(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@RequestParam String query) {
		return actorProfileService.searchPlayers(currentUser.id(), projectId, query);
	}

	@Operation(summary = "Get an actor's profile", description = "The latest trait snapshot of the actor, with the actor's session activity")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The traits of the snapshot")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "503")
	@GetMapping("/profile")
	public ActorProfileResponse profile(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Parameter(description = "Kind of the actor") @RequestParam String kind,
		@Parameter(description = "The actor's id within the kind") @RequestParam String id) {
		return actorProfileService.profile(currentUser.id(), projectId, kind, id);
	}

	@Operation(summary = "Get player activity", description = "Sessions and visits are clipped to the selected range. Includes up to 5,000 sessions and visits combined, newest first, and the 20 most recent events.")
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "503")
	@GetMapping("/players/{playerId}/activity")
	public PlayerActivityResponse activity(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID playerId, @RequestParam Instant from, @RequestParam Instant to) {
		return playerActivityService.activity(currentUser.id(), projectId, playerId, from, to);
	}
}

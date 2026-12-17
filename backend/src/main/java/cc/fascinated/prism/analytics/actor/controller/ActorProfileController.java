package cc.fascinated.prism.analytics.actor.controller;

import cc.fascinated.prism.analytics.actor.dto.ActorProfileResponse;
import cc.fascinated.prism.analytics.actor.service.ActorProfileService;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.SessionRequired;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Instant;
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

	public ActorProfileController(ActorProfileService actorProfileService) {
		this.actorProfileService = actorProfileService;
	}

	@Operation(summary = "Get an actor's profile", description = "The newest retained trait snapshot of the actor, read as of a time, with the actor's session activity")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The traits of the snapshot")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "503")
	@GetMapping("/profile")
	public ActorProfileResponse profile(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Parameter(description = "Kind of the actor") @RequestParam String kind,
		@Parameter(description = "The actor's id within the kind") @RequestParam String id,
		@Parameter(description = "Read the profile as of this time; defaults to now") @RequestParam(required = false) Instant at) {
		return actorProfileService.profile(currentUser.id(), projectId, kind, id, at);
	}
}

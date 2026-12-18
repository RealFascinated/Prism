package cc.fascinated.prism.analytics.actor.controller;

import cc.fascinated.prism.analytics.actor.dto.ActorKindResponse;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.SessionRequired;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class ActorKindController {

	private final ActorKindService actorKindService;

	public ActorKindController(ActorKindService actorKindService) {
		this.actorKindService = actorKindService;
	}

	@Operation(summary = "List actor kinds", description = "The kinds this project has enabled, with any pending change")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The enabled kinds")
	@ApiResponse(responseCode = "404")
	@GetMapping("/projects/{projectId}/actor-kinds")
	public List<ActorKindResponse> listKinds(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId) {
		return actorKindService.listKinds(currentUser.id(), projectId);
	}
}

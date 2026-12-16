package cc.fascinated.prism.analytics.actor.controller;

import cc.fascinated.prism.analytics.actor.dto.ActorKindRequest;
import cc.fascinated.prism.analytics.actor.dto.ActorKindResponse;
import cc.fascinated.prism.analytics.actor.dto.ActorPresetResponse;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.SessionRequired;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class ActorKindController {

	private final ActorKindService actorKindService;

	public ActorKindController(ActorKindService actorKindService) {
		this.actorKindService = actorKindService;
	}

	@Operation(summary = "List actor presets", description = "The presets this project's type offers")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The offered presets")
	@ApiResponse(responseCode = "404")
	@GetMapping("/projects/{projectId}/actor-presets")
	public List<ActorPresetResponse> listPresets(@CurrentUser AuthenticatedUser currentUser,
		@PathVariable UUID projectId) {
		return actorKindService.listPresets(currentUser.id(), projectId);
	}

	@Operation(summary = "List actor kinds", description = "The kinds this project has enabled, with any pending change")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The enabled kinds")
	@ApiResponse(responseCode = "404")
	@GetMapping("/projects/{projectId}/actor-kinds")
	public List<ActorKindResponse> listKinds(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId) {
		return actorKindService.listKinds(currentUser.id(), projectId);
	}

	@Operation(summary = "Enable or edit an actor kind",
		description = "Send expectedRevision 0 to enable a kind. Send the revision you loaded to change an enabled kind; the change applies after the kind is rebuilt")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "200", description = "The kind after the change")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@PutMapping("/projects/{projectId}/actor-kinds/{kind}")
	public ActorKindResponse putKind(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable String kind, @Valid @RequestBody ActorKindRequest request) {
		return actorKindService.putKind(currentUser.id(), projectId, kind, request);
	}
}

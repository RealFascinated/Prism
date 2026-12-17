package cc.fascinated.prism.analytics.actor.controller;

import cc.fascinated.prism.analytics.query.dto.PlaytimeRankingResponse;
import cc.fascinated.prism.analytics.query.service.ActorRankingService;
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
public class ActorRankingController {

	private final ActorRankingService actorRankingService;

	public ActorRankingController(ActorRankingService actorRankingService) {
		this.actorRankingService = actorRankingService;
	}

	@Operation(summary = "Rank an actor kind by playtime", description = "The actors that started a session in the range, longest connected time first")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The ranking, with rows once its status is ok")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "503")
	@GetMapping("/playtime-ranking")
	public PlaytimeRankingResponse playtimeRanking(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Parameter(description = "Kind of the actors") @RequestParam String kind,
		@Parameter(description = "Start of the range, inclusive") @RequestParam Instant from,
		@Parameter(description = "End of the range, exclusive") @RequestParam Instant to,
		@Parameter(description = "Narrow to one server") @RequestParam(name = "server_scope", required = false) UUID serverScope,
		@Parameter(description = "Most rows to return, from 1 to 50") @RequestParam(required = false) Integer limit) {
		return actorRankingService.ranking(currentUser.id(), projectId, kind, from, to,
			serverScope == null ? null : serverScope.toString(), limit);
	}
}

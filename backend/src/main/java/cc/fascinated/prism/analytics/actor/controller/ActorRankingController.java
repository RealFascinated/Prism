package cc.fascinated.prism.analytics.actor.controller;

import cc.fascinated.prism.analytics.query.dto.activity.PlaytimeRankingResponse;
import cc.fascinated.prism.analytics.query.dto.retention.RetentionRankingResponse;
import cc.fascinated.prism.analytics.query.service.actor.ActorRankingService;
import cc.fascinated.prism.analytics.query.service.actor.ActorRetentionRankingService;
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
	private final ActorRetentionRankingService actorRetentionRankingService;

	public ActorRankingController(ActorRankingService actorRankingService,
		ActorRetentionRankingService actorRetentionRankingService) {
		this.actorRankingService = actorRankingService;
		this.actorRetentionRankingService = actorRetentionRankingService;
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

	@Operation(summary = "Rank acquisition groups by day 7 return", description = "The groups of the actor kind's first-touch dimension with the highest day 7 return of players who entered in the range")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The ranking, with rows once its status is ok")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "503")
	@GetMapping("/retention-ranking")
	public RetentionRankingResponse retentionRanking(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Parameter(description = "Kind of the actors") @RequestParam String kind,
		@Parameter(description = "First-touch dimension to rank by") @RequestParam(name = "acquisition_dimension") String acquisitionDimension,
		@Parameter(description = "Start of the range, inclusive") @RequestParam Instant from,
		@Parameter(description = "End of the range, exclusive") @RequestParam Instant to,
		@Parameter(description = "Narrow to one server") @RequestParam(name = "server_scope", required = false) UUID serverScope,
		@Parameter(description = "Most rows to return, from 1 to 50; defaults to 10") @RequestParam(required = false) Integer limit) {
		return actorRetentionRankingService.ranking(currentUser.id(), projectId, kind, acquisitionDimension, from, to,
			serverScope == null ? null : serverScope.toString(), limit);
	}
}

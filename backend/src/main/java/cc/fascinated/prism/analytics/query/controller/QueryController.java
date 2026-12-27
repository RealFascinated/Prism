package cc.fascinated.prism.analytics.query.controller;

import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.SessionRequired;
import cc.fascinated.prism.analytics.query.dto.batch.BatchQueryRequest;
import cc.fascinated.prism.analytics.query.dto.batch.BatchQueryResponse;
import cc.fascinated.prism.analytics.query.dto.property.PropertyValuesResponse;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.service.QueryBatchService;
import cc.fascinated.prism.analytics.query.service.QueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/projects/{projectId}")
public class QueryController {

	private final QueryService queryService;
	private final QueryBatchService queryBatchService;

	public QueryController(QueryService queryService, QueryBatchService queryBatchService) {
		this.queryService = queryService;
		this.queryBatchService = queryBatchService;
	}

	@Operation(summary = "Query events")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "200", description = "Time series for the query")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "503")
	@PostMapping("/query")
	public QueryResponse query(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@RequestBody QueryRequest request) {
		return queryService.query(currentUser.id(), projectId, request);
	}

	@Operation(summary = "Query events in batch", description = "Runs up to the batch limit of queries; a query that fails is reported in its own slot")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "200", description = "One result per query, in request order")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@PostMapping("/query/batch")
	public BatchQueryResponse queryBatch(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@RequestBody BatchQueryRequest request) {
		return queryBatchService.query(currentUser.id(), projectId, request);
	}

	@Operation(summary = "Suggest property values", description = "Values seen in the last 7 days, most frequent first")
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "503")
	@GetMapping("/properties/{key}/values")
	public PropertyValuesResponse propertyValues(@CurrentUser AuthenticatedUser currentUser,
		@PathVariable UUID projectId, @PathVariable String key,
		@Parameter(description = "Only values starting with this text") @RequestParam(required = false) String prefix,
		@Parameter(description = "Only look at this event") @RequestParam(name = "event_name", required = false) String eventName,
		@Parameter(description = "Number of values to return") @RequestParam(required = false) Integer limit,
			@Parameter(description = "Kind of the actors; required when the key is actor_id") @RequestParam(name = "actor_kind", required = false) String actorKind) {
		return queryService.propertyValues(currentUser.id(), projectId, key, eventName, prefix, limit, actorKind);
	}
}

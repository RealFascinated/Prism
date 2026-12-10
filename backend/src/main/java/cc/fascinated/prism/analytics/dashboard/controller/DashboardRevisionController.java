package cc.fascinated.prism.analytics.dashboard.controller;

import cc.fascinated.prism.analytics.dashboard.dto.DashboardResponse;
import cc.fascinated.prism.analytics.dashboard.dto.DashboardRevisionPage;
import cc.fascinated.prism.analytics.dashboard.dto.DashboardRevisionResponse;
import cc.fascinated.prism.analytics.dashboard.service.DashboardRevisionService;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.SessionRequired;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/dashboards/{dashboardId}/revisions")
public class DashboardRevisionController {

	private final DashboardRevisionService revisionService;

	public DashboardRevisionController(DashboardRevisionService revisionService) {
		this.revisionService = revisionService;
	}

	@Operation(summary = "List dashboard revisions")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "A page of revisions, newest first, without definitions")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@GetMapping
	public DashboardRevisionPage list(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID dashboardId,
		@Parameter(description = "The nextCursor of the previous page") @RequestParam(required = false) String cursor,
		@Parameter(description = "Revisions per page") @RequestParam(required = false) Integer limit) {
		return revisionService.list(currentUser.id(), projectId, dashboardId, cursor, limit);
	}

	@Operation(summary = "Get a dashboard revision")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The revision with its definition")
	@ApiResponse(responseCode = "404")
	@GetMapping("/{revisionNumber}")
	public DashboardRevisionResponse get(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID dashboardId, @PathVariable int revisionNumber) {
		return revisionService.get(currentUser.id(), projectId, dashboardId, revisionNumber);
	}

	@Operation(summary = "Restore a dashboard revision", description = "Saves the revision's content as a new revision")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "200", description = "The restored dashboard")
	@ApiResponse(responseCode = "403")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@ApiResponse(responseCode = "422")
	@PostMapping("/{revisionNumber}/restore")
	public DashboardResponse restore(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID dashboardId, @PathVariable int revisionNumber) {
		return revisionService.restore(currentUser.id(), projectId, dashboardId, revisionNumber, null);
	}
}

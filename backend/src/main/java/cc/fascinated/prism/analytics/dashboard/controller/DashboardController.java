package cc.fascinated.prism.analytics.dashboard.controller;

import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.SessionRequired;
import cc.fascinated.prism.analytics.dashboard.dto.CreateDashboardRequest;
import cc.fascinated.prism.analytics.dashboard.dto.DashboardResponse;
import cc.fascinated.prism.analytics.dashboard.dto.DashboardSummaryResponse;
import cc.fascinated.prism.analytics.dashboard.dto.UpdateDashboardRequest;
import cc.fascinated.prism.analytics.dashboard.service.DashboardService;
import cc.fascinated.prism.analytics.dashboard.validation.DashboardDefinitionValidator;
import io.swagger.v3.oas.annotations.Operation;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1")
public class DashboardController {

	private final DashboardService dashboardService;
	private final DashboardDefinitionValidator validator;

	public DashboardController(DashboardService dashboardService, DashboardDefinitionValidator validator) {
		this.dashboardService = dashboardService;
		this.validator = validator;
	}

	@Operation(summary = "Get the dashboard definition schema", description = "The JSON Schema every dashboard definition must follow")
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@GetMapping("/dashboard-schema")
	public Object schema() {
		return validator.schemaDocument();
	}

	@Operation(summary = "Create a dashboard")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "201", description = "The new dashboard")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "403")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@PostMapping("/projects/{projectId}/dashboards")
	@ResponseStatus(HttpStatus.CREATED)
	public DashboardResponse create(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Valid @RequestBody CreateDashboardRequest request) {
		return dashboardService.create(currentUser.id(), projectId, request.name(),
			request.definition(), null);
	}

	@Operation(summary = "List dashboards")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The project's dashboards by name, without definitions")
	@ApiResponse(responseCode = "404")
	@GetMapping("/projects/{projectId}/dashboards")
	public List<DashboardSummaryResponse> list(@CurrentUser AuthenticatedUser currentUser,
		@PathVariable UUID projectId) {
		return dashboardService.list(currentUser.id(), projectId);
	}

	@Operation(summary = "Get a dashboard")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The dashboard with its definition")
	@ApiResponse(responseCode = "404")
	@GetMapping("/projects/{projectId}/dashboards/{dashboardId}")
	public DashboardResponse get(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID dashboardId) {
		return dashboardService.get(currentUser.id(), projectId, dashboardId);
	}

	@Operation(summary = "Get the project overview dashboard")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "A dashboard definition")
	@ApiResponse(responseCode = "404")
	@GetMapping("/projects/{projectId}/overview-dashboard")
	public Object overview(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId) {
		return dashboardService.overview(currentUser.id(), projectId);
	}

	@Operation(summary = "Update a dashboard")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "200", description = "The updated dashboard")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "403")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@PutMapping("/projects/{projectId}/dashboards/{dashboardId}")
	public DashboardResponse update(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID dashboardId, @Valid @RequestBody UpdateDashboardRequest request) {
		return dashboardService.update(currentUser.id(), projectId, dashboardId, request.name(),
			request.definition(), request.version(), null);
	}

	@Operation(summary = "Delete a dashboard")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "204")
	@ApiResponse(responseCode = "403")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@DeleteMapping("/projects/{projectId}/dashboards/{dashboardId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void delete(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID dashboardId) {
		dashboardService.delete(currentUser.id(), projectId, dashboardId);
	}

	@Operation(summary = "Star a dashboard")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "204")
	@ApiResponse(responseCode = "404")
	@PutMapping("/projects/{projectId}/dashboards/{dashboardId}/star")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void star(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID dashboardId) {
		dashboardService.setStarred(currentUser.id(), projectId, dashboardId, true);
	}

	@Operation(summary = "Unstar a dashboard")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "204")
	@ApiResponse(responseCode = "404")
	@DeleteMapping("/projects/{projectId}/dashboards/{dashboardId}/star")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void unstar(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable UUID dashboardId) {
		dashboardService.setStarred(currentUser.id(), projectId, dashboardId, false);
	}
}

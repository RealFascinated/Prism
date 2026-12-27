package cc.fascinated.prism.analytics.metrics.controller;

import cc.fascinated.prism.analytics.metrics.dto.cleanup.DeleteMetricsRequest;
import cc.fascinated.prism.analytics.metrics.dto.cleanup.MetricDataPreviewResponse;
import cc.fascinated.prism.analytics.metrics.dto.cleanup.MetricDataSelection;
import cc.fascinated.prism.analytics.metrics.dto.cleanup.UnusedMetricResponse;
import cc.fascinated.prism.analytics.metrics.service.MetricCleanupService;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.SessionRequired;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/metrics")
public class MetricCleanupController {

	private final MetricCleanupService cleanupService;

	public MetricCleanupController(MetricCleanupService cleanupService) {
		this.cleanupService = cleanupService;
	}

	@Operation(summary = "List unused metrics", description = "Metrics not seen for 90 days that no dashboard uses")
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "404")
	@GetMapping("/unused")
	public List<UnusedMetricResponse> unused(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId) {
		return cleanupService.listUnused(currentUser.id(), projectId);
	}

	@Operation(summary = "Delete unused metrics")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "204")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@DeleteMapping
	public void deleteMetrics(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Valid @RequestBody DeleteMetricsRequest request) {
		cleanupService.deleteMetrics(currentUser.id(), projectId, request);
	}

	@Operation(summary = "Count the points a deletion would remove")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@PostMapping("/data/preview")
	public MetricDataPreviewResponse previewData(@CurrentUser AuthenticatedUser currentUser,
		@PathVariable UUID projectId, @Valid @RequestBody MetricDataSelection selection) {
		return cleanupService.previewData(currentUser.id(), projectId, selection);
	}

	@Operation(summary = "Delete points of a metric", description = "Removes the points in a time range and for the matching label values. The metric stays")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "204")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@DeleteMapping("/data")
	public void deleteData(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Valid @RequestBody MetricDataSelection selection) {
		cleanupService.deleteData(currentUser.id(), projectId, selection);
	}
}

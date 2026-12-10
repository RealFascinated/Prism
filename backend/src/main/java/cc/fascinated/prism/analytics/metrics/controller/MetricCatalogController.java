package cc.fascinated.prism.analytics.metrics.controller;

import cc.fascinated.prism.analytics.metrics.dto.MetricCardinalityResponse;
import cc.fascinated.prism.analytics.metrics.dto.MetricLabelValue;
import cc.fascinated.prism.analytics.metrics.dto.MetricLabelsResponse;
import cc.fascinated.prism.analytics.metrics.dto.MetricResponse;
import cc.fascinated.prism.analytics.metrics.dto.MetricSeriesResponse;
import cc.fascinated.prism.analytics.metrics.service.MetricCatalogService;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.SessionRequired;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/metrics")
public class MetricCatalogController {

	private final MetricCatalogService catalogService;

	public MetricCatalogController(MetricCatalogService catalogService) {
		this.catalogService = catalogService;
	}

	@Operation(summary = "List metrics", description = "Metrics that received data, with their kind and series count")
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@GetMapping
	public List<MetricResponse> metrics(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@Parameter(description = "Only names starting with this text") @RequestParam(required = false) String prefix,
		@Parameter(description = "Number of metrics to return") @RequestParam(required = false) Integer limit) {
		return catalogService.listMetrics(currentUser.id(), projectId, prefix, limit);
	}

	@Operation(summary = "Metric cardinality", description = "Series in the project against the limits, and the metrics with the most series")
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@GetMapping("/cardinality")
	public MetricCardinalityResponse cardinality(@CurrentUser AuthenticatedUser currentUser,
		@PathVariable UUID projectId,
		@Parameter(description = "Number of metrics in the top list") @RequestParam(required = false) Integer limit) {
		return catalogService.cardinality(currentUser.id(), projectId, limit);
	}

	@Operation(summary = "List label keys of a metric")
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "404")
	@GetMapping("/{metric}/labels")
	public MetricLabelsResponse labels(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable String metric) {
		return catalogService.listLabels(currentUser.id(), projectId, metric);
	}

	@Operation(summary = "List values of a label")
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@GetMapping("/{metric}/labels/{key}/values")
	public List<MetricLabelValue> labelValues(@CurrentUser AuthenticatedUser currentUser,
		@PathVariable UUID projectId, @PathVariable String metric, @PathVariable String key,
		@Parameter(description = "Only values starting with this text") @RequestParam(required = false) String prefix,
		@Parameter(description = "Number of values to return") @RequestParam(required = false) Integer limit) {
		return catalogService.listLabelValues(currentUser.id(), projectId, metric, key, prefix, limit);
	}

	@Operation(summary = "List series of a metric")
	@SessionRequired
	@ApiResponse(responseCode = "200")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "404")
	@GetMapping("/{metric}/series")
	public List<MetricSeriesResponse> series(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@PathVariable String metric,
		@Parameter(description = "Only series with these label values, as `label.<key>=<value>` parameters") @RequestParam(required = false) Map<String, String> parameters,
		@Parameter(description = "Number of series to return") @RequestParam(required = false) Integer limit) {
		return catalogService.listSeries(currentUser.id(), projectId, metric, labelFilters(parameters), limit);
	}

	private static Map<String, String> labelFilters(Map<String, String> parameters) {
		Map<String, String> labels = new LinkedHashMap<>();
		if (parameters != null) {
			parameters.forEach((name, value) -> {
				if (name.startsWith("label.")) {
					labels.put(name.substring("label.".length()), value);
				}
			});
		}
		return labels;
	}
}

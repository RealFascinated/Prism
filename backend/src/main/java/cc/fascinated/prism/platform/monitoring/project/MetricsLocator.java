package cc.fascinated.prism.platform.monitoring.project;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.analytics.dashboard.builtin.BuiltinDashboards;
import cc.fascinated.prism.platform.monitoring.MonitoringProperties;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Finds the internal project and pairs it with the metrics dashboard, for the admin page that shows it.
 */
@Service
public class MetricsLocator {

	private final MonitoringProperties properties;
	private final ProjectRepository projectRepository;
	private final BuiltinDashboards builtinDashboards;

	public MetricsLocator(MonitoringProperties properties, ProjectRepository projectRepository,
		BuiltinDashboards builtinDashboards) {
		this.properties = properties;
		this.projectRepository = projectRepository;
		this.builtinDashboards = builtinDashboards;
	}

	/**
	 * Looks up where Prism's own metrics are.
	 *
	 * @return the project and the metrics dashboard
	 * @throws ApiException 404 {@code metrics_unavailable} when self-monitoring is off or the project does not exist
	 */
	public MetricsLocationResponse locate() {
		if (!properties.internal().enabled()) {
			throw unavailable();
		}
		ProjectRow project = projectRepository.findSystemProject().orElseThrow(MetricsLocator::unavailable);
		return new MetricsLocationResponse(project.getId(), project.getSlug(), builtinDashboards.prismMetrics());
	}

	private static ApiException unavailable() {
		return new ApiException(HttpStatus.NOT_FOUND, "metrics_unavailable", "Metrics are not available");
	}
}

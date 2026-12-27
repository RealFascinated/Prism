package cc.fascinated.prism.platform.monitoring.project;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * Where Prism's own metrics live and how to show them.
 *
 * @param projectId   the internal project
 * @param projectSlug its slug
 * @param definition  the metrics dashboard, defined in code; its panels query the internal project
 */
public record MetricsLocationResponse(UUID projectId, String projectSlug,
	@Schema(implementation = Object.class) JsonNode definition) {
}

package cc.fascinated.prism.analytics.dashboard.dto;

import cc.fascinated.prism.analytics.dashboard.model.DashboardRow;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public record DashboardResponse(UUID id, String name,
	@Schema(implementation = Object.class) JsonNode definition,
	@Schema(description = "Send this back when updating") int version, boolean starred, Instant createdAt,
	Instant updatedAt) {

	/**
	 * Maps a stored dashboard to its API response. Shared by the dashboard and revision services so both return the
	 * same shape.
	 *
	 * @param jsonMapper parses the stored definition
	 * @param dashboard the stored dashboard
	 * @param starred whether the caller has starred it
	 * @return the response
	 */
	public static DashboardResponse of(JsonMapper jsonMapper, DashboardRow dashboard, boolean starred) {
		return new DashboardResponse(dashboard.getId(), dashboard.getName(),
			jsonMapper.readTree(dashboard.getDefinition()), dashboard.getVersion(), starred, dashboard.getCreatedAt(),
			dashboard.getUpdatedAt());
	}
}

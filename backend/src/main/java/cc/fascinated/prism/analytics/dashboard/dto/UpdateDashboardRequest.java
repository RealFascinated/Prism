package cc.fascinated.prism.analytics.dashboard.dto;

import cc.fascinated.prism.analytics.dashboard.validation.DashboardDefinitionValidator;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

public record UpdateDashboardRequest(
	@NotBlank @Size(max = DashboardDefinitionValidator.MAX_NAME_LENGTH) @Schema(description = "Unique within the project") String name,
	@NotNull @Schema(implementation = Object.class, description = "Follows the schema from the dashboard schema endpoint") JsonNode definition,
	@NotNull @Schema(description = "The version you last read") Integer version) {
}

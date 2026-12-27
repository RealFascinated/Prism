package cc.fascinated.prism.analytics.query.dto;

import cc.fascinated.prism.analytics.query.compiler.shared.model.Aggregation;
import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The first stage of a two-stage query: one value per bucket and inner group, which the outer aggregation then
 * combines.
 *
 * @param groupBy     properties, {@code actor_id} or {@code event_name} that define the inner groups
 * @param aggregation how each inner group is reduced
 * @param property    property to aggregate instead of the event value
 */
public record QueryInner(
	@JsonProperty("group_by") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> groupBy,
	@JsonProperty("aggregation") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, implementation = Aggregation.class) String aggregation,
	@OptionalProperty @JsonProperty("property") String property) {
}

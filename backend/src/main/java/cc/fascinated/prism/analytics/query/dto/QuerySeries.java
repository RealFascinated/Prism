package cc.fascinated.prism.analytics.query.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;

/**
 * One line of a chart.
 *
 * @param group  the group-by values of this series; empty when the query has no group by
 * @param values one number per entry of the response's {@code timestamps}; null where there is no value
 */
public record QuerySeries(
	@JsonProperty("group") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, String> group,
	@JsonProperty("values") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Double> values) {
}

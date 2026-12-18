package cc.fascinated.prism.analytics.query.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import tools.jackson.databind.annotation.JsonSerialize;
import java.util.Map;

/**
 * One line of a chart.
 *
 * @param metric the key of the metric this series plots; only present when the query has {@code metrics}
 * @param group  the group-by values of this series; empty when the query has no group by
 * @param values one number per entry of the response's {@code timestamps}; null where there is no value
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record QuerySeries(
	@OptionalProperty @JsonProperty("metric") @Schema(description = "Key of the metric this series plots. Only with `metrics`.") String metric,
	@JsonProperty("group") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, String> group,
	@JsonProperty("values") @JsonSerialize(using = SeriesValuesSerializer.class) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Double> values) {
}

package cc.fascinated.prism.analytics.query.dto;

import cc.fascinated.prism.analytics.query.compiler.Aggregation;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One named column of a table query.
 *
 * @param key         column name: lowercase letters, digits and underscores, starting with a letter, at most 32 characters; unique in the query
 * @param aggregation how the events of each row are reduced
 * @param property    property to aggregate instead of the event value
 */
public record QueryMetric(
	@JsonProperty("key") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String key,
	@JsonProperty("aggregation") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, implementation = Aggregation.class) String aggregation,
	@JsonProperty("property") String property) {
}

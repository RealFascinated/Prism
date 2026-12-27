package cc.fascinated.prism.analytics.query.dto;

import cc.fascinated.prism.analytics.query.compiler.shared.model.FilterOperator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One condition on the events of a query.
 *
 * @param property the property name, {@code actor_id} or {@code event_name}
 * @param op       the comparison
 * @param value    a string, number or boolean; a list of them for {@code in}; a number for {@code gt} and {@code lt}; text for the string operators
 */
public record QueryFilter(
	@JsonProperty("property") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String property,
	@JsonProperty("op") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, implementation = FilterOperator.class) String op,
	@JsonProperty("value") @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
		description = "A string, number or boolean. A list of them for `in`. A number for `gt` and `lt`.") Object value) {
}

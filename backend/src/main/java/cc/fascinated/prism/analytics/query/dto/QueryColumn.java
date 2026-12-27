package cc.fascinated.prism.analytics.query.dto;

import cc.fascinated.prism.analytics.query.compiler.shared.model.ColumnType;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One column of a table result.
 *
 * @param key  the {@code group_by} field or the metric key
 * @param type whether the column holds group values (text) or a metric (number)
 */
public record QueryColumn(
	@JsonProperty("key") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String key,
	@JsonProperty("type") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, implementation = ColumnType.class) String type) {
}

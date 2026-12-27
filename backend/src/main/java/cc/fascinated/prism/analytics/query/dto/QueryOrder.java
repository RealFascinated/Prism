package cc.fascinated.prism.analytics.query.dto;

import cc.fascinated.prism.analytics.query.compiler.shared.model.SortDirection;
import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * How the rows of a table query are sorted.
 *
 * @param by        a metric key or a {@code group_by} field
 * @param direction defaults to {@code desc}
 */
public record QueryOrder(
	@JsonProperty("by") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String by,
	@OptionalProperty @JsonProperty("direction") @Schema(implementation = SortDirection.class, description = "Defaults to `desc`.") String direction) {
}

package cc.fascinated.prism.analytics.query.dto.actor;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Selects one acquisition group of a cohort query.
 *
 * @param present whether the group has a value; {@code false} selects the actors with no value for the dimension
 * @param value   the value of the group; required when {@code present} is true and left out otherwise
 */
public record QueryAcquisitionValue(
	@JsonProperty("present") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "False selects the actors with no value for the dimension.") boolean present,
	@OptionalProperty @JsonProperty("value") @Schema(maxLength = 256, description = "The first-touch value to select. Required when `present` is true.") String value) {
}

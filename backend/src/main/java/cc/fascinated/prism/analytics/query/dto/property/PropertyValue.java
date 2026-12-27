package cc.fascinated.prism.analytics.query.dto.property;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A value a property was seen with.
 *
 * @param value the value as text
 * @param count how many recent events carry it
 */
public record PropertyValue(
	@JsonProperty("value") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String value,
	@JsonProperty("count") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long count) {
}

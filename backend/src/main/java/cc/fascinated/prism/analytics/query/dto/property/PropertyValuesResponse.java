package cc.fascinated.prism.analytics.query.dto.property;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * Suggested values for a property, most frequent first.
 *
 * @param values the suggestions
 */
public record PropertyValuesResponse(
	@JsonProperty("values") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PropertyValue> values) {
}

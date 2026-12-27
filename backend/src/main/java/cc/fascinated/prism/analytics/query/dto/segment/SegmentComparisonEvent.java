package cc.fascinated.prism.analytics.query.dto.segment;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * An event an actor must have sent on the comparison day. A property and a value narrow it to events whose property equals
 * the value.
 *
 * @param eventName the event name
 * @param property  the property key the event must carry with {@code value}, or {@code null}
 * @param value     the value the property must equal, or {@code null}
 */
public record SegmentComparisonEvent(
	@JsonProperty("event_name") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 128, description = "The event name.") String eventName,
	@OptionalProperty @JsonProperty("property") @Schema(maxLength = 64, description = "Optional property key the event must carry. Give `value` with it, and not otherwise.") String property,
	@OptionalProperty @JsonProperty("value") @Schema(maxLength = 256, description = "Optional value the property must equal. Give `property` with it, and not otherwise.") String value) {
}

package cc.fascinated.prism.analytics.query.dto.actor;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A numeric sample of one event property, grouped by an acquisition dimension. Used with the {@code actors} source, without
 * an aggregation, and answered in the response's {@code sample}. Not allowed on dashboards.
 *
 * @param eventName          the event whose property is sampled; the pack must declare the property as a number
 * @param property           the numeric property to sample
 * @param acquisitionDimension the first-touch dimension the sample is grouped by; the kind must declare it
 */
public record ActorSampleRequest(
	@JsonProperty("event_name") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 128,
		description = "The event whose property is sampled.") String eventName,
	@JsonProperty("property") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 128,
		description = "A numeric property of the event.") String property,
	@JsonProperty("acquisition_dimension") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 64,
		description = "The first-touch dimension of the kind to group the sample by.") String acquisitionDimension) {
}

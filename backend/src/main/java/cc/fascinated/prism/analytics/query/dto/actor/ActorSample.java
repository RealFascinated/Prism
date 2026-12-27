package cc.fascinated.prism.analytics.query.dto.actor;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The numeric sample answer: the event values of the window, grouped by acquisition value.
 *
 * @param status               {@code ok}, or {@code building} or {@code partial} when the actor snapshot cannot answer yet
 * @param eventName            the sampled event
 * @param property             the sampled property
 * @param acquisitionDimension the dimension the groups come from
 * @param groups               the acquisition values with the most samples, the Unknown group last
 * @param truncated            whether acquisition values were left out because there were more than the group limit
 */
public record ActorSample(
	@JsonProperty("status") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status,
	@JsonProperty("event_name") String eventName,
	@JsonProperty("property") String property,
	@JsonProperty("acquisition_dimension") String acquisitionDimension,
	@JsonProperty("groups") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ActorSampleGroup> groups,
	@JsonProperty("truncated") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean truncated) {

	/**
	 * One acquisition group of the sample.
	 *
	 * @param value   the acquisition value, or null for actors with no value recorded for the dimension
	 * @param actors  distinct actors with at least one sample in the group
	 * @param samples the event values in the group
	 * @param p50     the median sampled value
	 * @param p95     the 95th percentile of the sampled values
	 */
	public record ActorSampleGroup(
		@OptionalProperty @JsonProperty("value") @Schema(description = "The acquisition value. Null for the Unknown group, where the dimension has no value.") String value,
		@JsonProperty("actors") long actors,
		@JsonProperty("samples") long samples,
		@JsonProperty("p50") double p50,
		@JsonProperty("p95") double p95) {
	}
}

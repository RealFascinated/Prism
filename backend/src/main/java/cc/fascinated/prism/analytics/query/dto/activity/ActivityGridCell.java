package cc.fascinated.prism.analytics.query.dto.activity;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One weekday and UTC hour of the activity grid.
 *
 * @param weekday       ISO weekday, Monday as 1 and Sunday as 7
 * @param hour          UTC hour of the day, from 0 to 23
 * @param observedHours hours of this weekday and hour that the data covers
 * @param averageActors mean distinct actors active in those hours; null when no hour was observed
 */
public record ActivityGridCell(
	@JsonProperty("weekday") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1", maximum = "7") int weekday,
	@JsonProperty("hour") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0", maximum = "23") int hour,
	@JsonProperty("observed_hours") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long observedHours,
	@OptionalProperty @JsonProperty("average_actors") @Schema(description = "Null when no hour of the cell was observed.") Double averageActors) {
}

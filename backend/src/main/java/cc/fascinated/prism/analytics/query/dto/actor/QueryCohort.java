package cc.fascinated.prism.analytics.query.dto.actor;

import cc.fascinated.prism.analytics.query.dto.QueryFilter;
import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * A group of actors: those with at least one matching event in the query's time range. The query only counts events
 * of these actors.
 *
 * @param eventName the event an actor must have had
 * @param filters   conditions that event must meet; they count towards the filter limit of the query
 */
public record QueryCohort(
	@JsonProperty("event_name") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String eventName,
	@OptionalProperty @JsonProperty("filters") List<QueryFilter> filters) {
}

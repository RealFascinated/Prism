package cc.fascinated.prism.analytics.query.dto.retention;

import cc.fascinated.prism.analytics.query.dto.actor.ActorCoverageResponse;
import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * A day 7 return ranking answer. Rows are null unless {@code status} is {@code ok}, so a ranking the data cannot give
 * yet never shows a partial order.
 *
 * @param status   {@code ok}, {@code building} while the kind's history is being built, or {@code partial} when no day is settled yet
 * @param coverage the coverage of the snapshot the ranking was read from
 * @param rows     the acquisition groups, highest return rate first, at most the requested limit
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RetentionRankingResponse(
	@JsonProperty("status") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"ok", "building", "partial"}) String status,
	@JsonProperty("coverage") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ActorCoverageResponse coverage,
	@OptionalProperty @JsonProperty("rows") List<RetentionRankingRow> rows) {
}

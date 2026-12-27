package cc.fascinated.prism.analytics.query.dto.batch;

import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The outcome of one query of a batch: exactly one of the two fields is set.
 *
 * @param response the answer, as a single query request returns it
 * @param error    why the query failed
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record BatchQueryResult(
	@OptionalProperty @JsonProperty("response") @Schema(description = "Set when the query succeeded.") QueryResponse response,
	@OptionalProperty @JsonProperty("error") @Schema(description = "Set when the query failed.") BatchQueryError error) {
}

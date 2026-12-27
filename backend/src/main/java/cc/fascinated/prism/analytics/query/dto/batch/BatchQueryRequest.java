package cc.fascinated.prism.analytics.query.dto.batch;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

import cc.fascinated.prism.analytics.query.dto.QueryRequest;

public record BatchQueryRequest(
	@JsonProperty("queries") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The queries to run, answered in the same order. Identical queries run once.") List<QueryRequest> queries) {
}

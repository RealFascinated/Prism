package cc.fascinated.prism.analytics.query.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public record BatchQueryRequest(
	@JsonProperty("queries") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The queries to run, answered in the same order. Identical queries run once.") List<QueryRequest> queries) {
}

package cc.fascinated.prism.analytics.query.dto.batch;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public record BatchQueryResponse(
	@JsonProperty("results") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<BatchQueryResult> results) {
}

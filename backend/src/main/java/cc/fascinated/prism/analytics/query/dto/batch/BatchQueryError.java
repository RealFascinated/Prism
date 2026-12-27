package cc.fascinated.prism.analytics.query.dto.batch;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

public record BatchQueryError(
	@JsonProperty("status") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int status,
	@JsonProperty("code") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code,
	@JsonProperty("detail") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String detail) {
}

package cc.fascinated.prism.analytics.query.dto.retention;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Keeps the cohorts whose key matches the value.
 *
 * @param key   an allowed split key, or {@code dropped_off}
 * @param value the value to keep; {@code dropped} or {@code stayed} for {@code dropped_off}
 */
public record CohortMatrixFilter(
	@JsonProperty("key") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 64) String key,
	@JsonProperty("value") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 256) String value) {
}

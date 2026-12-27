package cc.fascinated.prism.analytics.metrics.dto.cleanup;

import cc.fascinated.prism.common.config.OptionalProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Map;

public record MetricDataSelection(
	@NotBlank @Size(max = 256) String metric,
	@OptionalProperty @Schema(description = "Start of the range, inclusive. Leave out for no lower bound") Instant from,
	@OptionalProperty @Schema(description = "End of the range, exclusive. Leave out for no upper bound") Instant to,
	@OptionalProperty @Schema(description = "Only series with these label values. Leave out for every series") @Size(max = 20, message = "Use at most 20 labels") Map<String, String> labels) {
}

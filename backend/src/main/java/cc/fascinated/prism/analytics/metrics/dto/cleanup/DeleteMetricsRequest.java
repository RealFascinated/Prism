package cc.fascinated.prism.analytics.metrics.dto.cleanup;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

public record DeleteMetricsRequest(
	@NotEmpty(message = "Choose at least one metric") @Size(max = 100, message = "Delete at most 100 metrics at a time") List<@NotBlank @Size(max = 256) String> names) {
}

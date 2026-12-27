package cc.fascinated.prism.analytics.ingest.validation.metric;

import cc.fascinated.prism.analytics.ingest.dto.RejectedMetric;
import java.util.List;

public record MetricValidationResult(List<ValidatedMetric> accepted, List<RejectedMetric> rejected) {
}

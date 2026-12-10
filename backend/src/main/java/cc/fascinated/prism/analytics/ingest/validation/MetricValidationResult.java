package cc.fascinated.prism.analytics.ingest.validation;

import cc.fascinated.prism.analytics.ingest.dto.RejectedMetric;
import java.util.List;

public record MetricValidationResult(List<ValidatedMetric> accepted, List<RejectedMetric> rejected) {
}

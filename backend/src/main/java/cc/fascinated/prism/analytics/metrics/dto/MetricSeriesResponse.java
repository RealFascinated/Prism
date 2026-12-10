package cc.fascinated.prism.analytics.metrics.dto;

import java.time.Instant;
import java.util.Map;

public record MetricSeriesResponse(Map<String, String> labels, String kind, Instant firstSeen, Instant lastSeen) {
}

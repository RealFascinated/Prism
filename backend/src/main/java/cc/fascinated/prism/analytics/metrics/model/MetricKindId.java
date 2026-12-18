package cc.fascinated.prism.analytics.metrics.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.UUID;

@Embeddable
public record MetricKindId(
	@Column(name = "project_id") UUID projectId,
	@Column(name = "metric") String metric) implements Serializable {
}

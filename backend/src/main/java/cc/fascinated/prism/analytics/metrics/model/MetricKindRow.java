package cc.fascinated.prism.analytics.metrics.model;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * A row of {@code metric_kinds}: the kind a project's metric was first reported as. Rows are only written by
 * {@code MetricKindRepository.establish}.
 */
@Entity
@Table(name = "metric_kinds")
@Getter
@NoArgsConstructor
public class MetricKindRow {

	@EmbeddedId
	private MetricKindId id;

	@Column(name = "kind", nullable = false)
	private String kind;
}

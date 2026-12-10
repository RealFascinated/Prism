package cc.fascinated.prism.analytics.usage.model;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * A row of {@code project_usage}. Rows are only written by the usage flush, as additive upserts.
 */
@Entity
@Table(name = "project_usage")
@Getter
@NoArgsConstructor
public class ProjectUsageRow {

	@EmbeddedId
	private ProjectUsageId id;

	@Column(name = "events", nullable = false)
	private long events;

	@Column(name = "raw_bytes", nullable = false)
	private long rawBytes;

	@Column(name = "batches", nullable = false)
	private long batches;

	@Column(name = "rejected_events", nullable = false)
	private long rejectedEvents;

	@Column(name = "metrics", nullable = false)
	private long metrics;
}

package cc.fascinated.prism.analytics.clickhouse.rebuild;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * The single row of {@code events_rebuild}. It is changed only by the atomic updates of {@link EventsRebuildRepository},
 * so this mapping is read-only.
 */
@Entity
@Table(name = "events_rebuild")
@Getter
@NoArgsConstructor
public class EventsRebuildRow {

	@Id
	private short id;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private EventsRebuildPhase phase;

	/** Every row received before this instant is in the new table; {@code null} until the copy has started. */
	@Column(name = "copied_until")
	private Instant copiedUntil;

	/** Whether a slice was started and not finished, so its rows in the new table cannot be trusted. */
	@Column(name = "slice_open", nullable = false)
	private boolean sliceOpen;

	@Column(name = "ingest_paused", nullable = false)
	private boolean ingestPaused;

	@Column(name = "paused_at")
	private Instant pausedAt;

	/** How many steps of the table swap have finished. */
	@Column(name = "switch_step", nullable = false)
	private int switchStep;

	@Column(name = "switched_at")
	private Instant switchedAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;
}

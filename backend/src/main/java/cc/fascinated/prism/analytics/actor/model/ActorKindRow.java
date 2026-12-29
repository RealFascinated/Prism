package cc.fascinated.prism.analytics.actor.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A row of {@code actor_kinds}: one actor kind enabled in a project. The published rules are {@code rules}; an edit waits
 * in {@code pendingRules} until its rebuild completes. Rules are kept as JSON text and parsed by the service, which owns
 * the strict format. The row is written by native statements in {@link
 * cc.fascinated.prism.analytics.actor.repository.ActorKindRepository}, so this mapping is read-only.
 */
@Entity
@Table(name = "actor_kinds")
@Getter
@NoArgsConstructor
public class ActorKindRow {

	@Id
	private UUID id;

	@Column(name = "project_id", nullable = false)
	private UUID projectId;

	@Column(nullable = false)
	private String kind;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(nullable = false, columnDefinition = "jsonb")
	private String rules;

	@Column(nullable = false)
	private long revision;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "pending_rules", columnDefinition = "jsonb")
	private String pendingRules;

	/** When the kind's data is covered up to; {@code null} until the first build completes. */
	@Column(name = "receipt_until")
	private Instant receiptUntil;

	@Column(name = "built_at")
	private Instant builtAt;

	@Column(name = "history_from")
	private Instant historyFrom;

	@Column(nullable = false)
	private long epoch;

	@Column(nullable = false)
	private boolean fenced;

	/** The newest revision readers may read. */
	@Column(name = "published_revision", nullable = false)
	private long publishedRevision;

	/** The replay everything stored of the kind came from; 0 until the first one completes. */
	@Column(nullable = false)
	private long build;

	/** The documents readers start from. */
	@Column(nullable = false)
	private long generation;

	/** The changes since those documents were made, oldest first. */
	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(name = "recent_generations", nullable = false, columnDefinition = "bigint[]")
	private List<Long> recentGenerations;

	/** The oldest revision that can still be read. */
	@Column(name = "readable_from", nullable = false)
	private long readableFrom;

	/** The oldest day that is kept; null until the kind is built. */
	@Column(name = "floor_day")
	private LocalDate floorDay;

	/** The last ingest group the published revision includes. */
	@Column(name = "ingest_cursor", nullable = false)
	private long ingestCursor;

	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(name = "voided_revisions", nullable = false, columnDefinition = "bigint[]")
	private List<Long> voidedRevisions;

	/** The names that were routed to partitions when the kind was built. */
	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(name = "routed_names", nullable = false, columnDefinition = "text[]")
	private List<String> routedNames;

	/** The partition of each routed name. */
	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(name = "routed_partitions", nullable = false, columnDefinition = "text[]")
	private List<String> routedPartitions;
}

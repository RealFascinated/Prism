package cc.fascinated.prism.analytics.actor.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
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

	/** When the build last attempted the kind, published or not; {@code null} before the first attempt. */
	@Column(name = "last_attempted_at")
	private Instant lastAttemptedAt;

	@Column(name = "history_from")
	private Instant historyFrom;

	@Column(nullable = false)
	private long epoch;

	@Column(nullable = false)
	private boolean fenced;

	/** The revision readers pin; advanced by the publish transaction, never by a rebuild. */
	@Column(name = "published_revision", nullable = false)
	private long publishedRevision;

	@Column(name = "activity_install_pending", nullable = false)
	private boolean activityInstallPending;

	/** Whether the open actor set has been filled from the stored sessions for kinds built before it was tracked. */
	@Column(name = "open_actors_initialized", nullable = false)
	private boolean openActorsInitialized;

	/**
	 * The rules revision the published sessions were built from. Staging an edit bumps {@code revision} and it stays
	 * unpublished until the publication applies it, so only a waiting edit puts the published rules one revision behind.
	 *
	 * @return the rules revision readers pin for first-touch reads
	 */
	public long publishedRulesRevision() {
		return pendingRules == null ? revision : revision - 1;
	}
}

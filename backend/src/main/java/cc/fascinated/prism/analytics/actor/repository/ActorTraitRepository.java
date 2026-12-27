package cc.fascinated.prism.analytics.actor.repository;

import cc.fascinated.prism.analytics.actor.dto.PlayerSearchResult;
import cc.fascinated.prism.analytics.actor.model.ActorKey;
import cc.fascinated.prism.analytics.actor.model.ActorTraitRow;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Writes the latest trait snapshot of each actor. The rows are written by ingest and read by the profile and ranking.
 */
public interface ActorTraitRepository extends JpaRepository<ActorTraitRow, ActorKey> {

	@Query(value = """
		SELECT actor_id, traits ->> 'player_name' AS name
		FROM actor_traits
		WHERE project_id = :projectId AND actor_kind = 'player'
			AND (strpos(lower(traits ->> 'player_name'), lower(:term)) > 0
				OR strpos(actor_id, lower(:term)) > 0)
		ORDER BY CASE WHEN actor_id = lower(:term) THEN 0
			WHEN lower(traits ->> 'player_name') = lower(:term) THEN 1
			WHEN starts_with(lower(traits ->> 'player_name'), lower(:term)) THEN 2
			ELSE 3 END, lower(traits ->> 'player_name'), actor_id
		LIMIT 20
		""", nativeQuery = true)
	List<PlayerSearchResult> searchPlayers(@Param("projectId") UUID projectId, @Param("term") String term);

	/**
	 * Finds the latest snapshot of one actor.
	 *
	 * @param projectId the project
	 * @param actorKind the actor kind
	 * @param actorId   the actor's id within the kind
	 * @return the snapshot, or empty when the actor has none
	 */
	Optional<ActorTraitRow> findByProjectIdAndActorKindAndActorId(UUID projectId, String actorKind, String actorId);

	/**
	 * Finds the latest snapshots of many actors of one kind in one query.
	 *
	 * @param projectId the project
	 * @param actorKind the actor kind
	 * @param actorIds  the actors' ids within the kind
	 * @return the snapshots of the actors that have one
	 */
	List<ActorTraitRow> findByProjectIdAndActorKindAndActorIdIn(UUID projectId, String actorKind,
		Collection<String> actorIds);

	/**
	 * Stores snapshots in one statement, replacing an actor's row only when the snapshot is newer. Newer means a later
	 * event time, or the same event time with a greater trait revision. An older or retried snapshot therefore never
	 * overwrites a newer one, and an equal one keeps the stored row, so retries are harmless.
	 * <p>
	 * The caller must pass each actor at most once: one statement cannot change the same row twice.
	 *
	 * @param projectId   the project the snapshots belong to
	 * @param actorKinds  the actor kind of each snapshot, parallel to the other arrays
	 * @param actorIds    the actor id of each snapshot
	 * @param traits      the trait object of each snapshot as JSON text
	 * @param observedAts the event time of each snapshot as ISO-8601 text with at most microsecond precision
	 * @param revisions   the trait revision of each snapshot as lowercase UUID text
	 */
	@Modifying
	@Query(value = "INSERT INTO actor_traits (project_id, actor_kind, actor_id, traits, observed_at, trait_revision) "
		+ "SELECT :projectId, t.kind, t.id, CAST(t.traits AS jsonb), t.observed_at, CAST(t.revision AS uuid) "
		+ "FROM unnest(CAST(:actorKinds AS text[]), CAST(:actorIds AS text[]), CAST(:traits AS text[]), "
		+ "CAST(:observedAts AS timestamptz[]), CAST(:revisions AS text[])) "
		+ "AS t(kind, id, traits, observed_at, revision) "
		+ "ON CONFLICT (project_id, actor_kind, actor_id) DO UPDATE "
		+ "SET traits = EXCLUDED.traits, observed_at = EXCLUDED.observed_at, trait_revision = EXCLUDED.trait_revision "
		+ "WHERE (actor_traits.observed_at, actor_traits.trait_revision) < (EXCLUDED.observed_at, EXCLUDED.trait_revision)",
		nativeQuery = true)
	void upsertLatest(@Param("projectId") UUID projectId, @Param("actorKinds") String[] actorKinds,
		@Param("actorIds") String[] actorIds, @Param("traits") String[] traits,
		@Param("observedAts") String[] observedAts, @Param("revisions") String[] revisions);
}

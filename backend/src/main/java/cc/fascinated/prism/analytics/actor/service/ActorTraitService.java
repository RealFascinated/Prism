package cc.fascinated.prism.analytics.actor.service;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.repository.ActorTraitRepository;
import cc.fascinated.prism.analytics.ingest.validation.ActorContextValidator;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import cc.fascinated.prism.common.exception.ApiException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores the latest trait snapshot of each actor in Postgres. Trait events never reach ClickHouse; ingest hands them
 * here, and the write has to succeed before the batch is acknowledged.
 */
@Service
public class ActorTraitService {

	private static final String INGEST_UNAVAILABLE = "ingest_unavailable";

	private final ActorTraitRepository actorTraitRepository;
	private final JsonMapper jsonMapper;

	/**
	 * @param actorTraitRepository writes the latest snapshot rows
	 * @param jsonMapper serialises the trait object
	 */
	public ActorTraitService(ActorTraitRepository actorTraitRepository, JsonMapper jsonMapper) {
		this.actorTraitRepository = actorTraitRepository;
		this.jsonMapper = jsonMapper;
	}

	/**
	 * Stores the accepted trait events of one batch. Each actor keeps only its newest snapshot in the batch, and the
	 * repository keeps that only if it is newer than the stored one. The bookkeeping keys are left out of the stored
	 * traits: the trait revision, the reporting layer and the kind's partition key.
	 *
	 * @param projectId   the project the events belong to
	 * @param rulesByKind the published rules of the kinds the events name, keyed by kind
	 * @param traitEvents the accepted trait events, possibly empty
	 * @throws ApiException 503 {@code ingest_unavailable} when Postgres cannot take the write, so the batch is retried
	 */
	@Transactional
	public void upsertLatest(UUID projectId, Map<String, ActorRules> rulesByKind, List<ValidatedEvent> traitEvents) {
		if (traitEvents.isEmpty()) {
			return;
		}
		Map<String, Snapshot> newestByActor = new LinkedHashMap<>();
		for (ValidatedEvent event : traitEvents) {
			Snapshot snapshot = snapshotOf(event, rulesByKind.get(event.actorKind()));
			newestByActor.merge(snapshot.actorKind() + "\u0000" + snapshot.actorId(), snapshot,
				(kept, candidate) -> candidate.isNewerThan(kept) ? candidate : kept);
		}
		List<Snapshot> snapshots = List.copyOf(newestByActor.values());
		try {
			actorTraitRepository.upsertLatest(projectId,
				column(snapshots, Snapshot::actorKind),
				column(snapshots, Snapshot::actorId),
				column(snapshots, Snapshot::traits),
				column(snapshots, snapshot -> snapshot.observedAt().toString()),
				column(snapshots, Snapshot::revision));
		} catch (DataAccessException exception) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, INGEST_UNAVAILABLE,
				"The data could not be saved. Try again with the same batch_id.", exception);
		}
	}

	/**
	 * Builds the stored form of one trait event.
	 *
	 * @param event the accepted trait event, which carries a valid UUIDv7 trait revision
	 * @param rules the published rules of the event's kind
	 * @return the snapshot to store
	 */
	private Snapshot snapshotOf(ValidatedEvent event, ActorRules rules) {
		Map<String, Object> traits = new LinkedHashMap<>(event.properties());
		String revision = UUID.fromString((String) traits.remove(ActorContextValidator.TRAIT_REVISION_KEY)).toString();
		traits.remove(ActorContextValidator.LAYER_KEY);
		if (rules.partition() != null) {
			traits.remove(rules.partition());
		}
		return new Snapshot(event.actorKind(), event.actorId(), event.timestamp().truncatedTo(ChronoUnit.MICROS),
			revision, jsonMapper.writeValueAsString(traits));
	}

	private static String[] column(List<Snapshot> snapshots, Function<Snapshot, String> field) {
		return snapshots.stream().map(field).toArray(String[]::new);
	}

	/**
	 * One actor's snapshot as stored. The revision is the lowercase UUID text, which orders like Postgres's {@code uuid}.
	 *
	 * @param actorKind the actor kind
	 * @param actorId   the actor id within the kind
	 * @param observedAt the event time, truncated to microseconds like the stored value
	 * @param revision  the trait revision as lowercase UUID text
	 * @param traits    the trait object as JSON text
	 */
	private record Snapshot(String actorKind, String actorId, Instant observedAt, String revision, String traits) {

		/**
		 * Newer means a later event time, or the same time with a greater revision. An exact tie keeps the stored row.
		 */
		boolean isNewerThan(Snapshot other) {
			int byObservedAt = observedAt.compareTo(other.observedAt());
			return byObservedAt != 0 ? byObservedAt > 0 : revision.compareTo(other.revision()) > 0;
		}
	}
}

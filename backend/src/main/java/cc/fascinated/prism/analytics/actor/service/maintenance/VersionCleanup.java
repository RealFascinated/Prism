package cc.fascinated.prism.analytics.actor.service.maintenance;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.clickhouse.maintenance.ClickHouseMutations;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;
import org.springframework.stereotype.Service;

/**
 * Removes session versions that no reader can use. Versions above the published revision belong to publications that
 * failed before their commit and are removed first. A superseded version is removed once a newer version of its session
 * has been written for longer than the reader lifetime, because only a reader pinned to an older revision could still
 * need it, and no such reader survives that long. A tombstone that is the newest version of its session goes with the
 * versions before it, since the session then reads as absent either way.
 * <p>
 * Every batch is one bounded mutation over a page of actors. The caller must hold the kind's build exclusion, so no
 * publication runs while versions are removed; the published revision is re-read before each batch.
 */
@Service
public class VersionCleanup {

	/** Actors per page, so one page of versions is held at a time. */
	private static final int ACTORS_PER_PAGE = 200;
	/** Version predicates per mutation, which bounds the statement size. */
	private static final int VERSIONS_PER_DELETE = 500;

	private static final String ABOVE_PUBLISHED_ACTORS = "SELECT DISTINCT actor_id FROM actor_sessions "
		+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND publish_revision > {revision:UInt64} ORDER BY actor_id LIMIT {limit:UInt64}";
	private static final String ACTOR_PAGE = "SELECT DISTINCT actor_id FROM actor_sessions "
		+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND actor_id > {after:String} AND publish_revision <= {revision:UInt64} "
		+ "ORDER BY actor_id LIMIT {limit:UInt64}";
	private static final String VERSIONS_OF_ACTORS = "SELECT actor_id, toString(scope) AS scope_name, partition_key, "
		+ "toUnixTimestamp64Milli(started_at) AS started_ms, publish_revision, toUInt64(superseded) AS superseded_flag, "
		+ "toUnixTimestamp64Milli(written_at) AS written_ms FROM actor_sessions "
		+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND actor_id IN {actorIds:Array(String)} AND publish_revision <= {revision:UInt64}";
	private static final String DELETE_ABOVE_PUBLISHED = "ALTER TABLE actor_sessions DELETE WHERE "
		+ "project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND actor_id IN {actorIds:Array(String)} AND publish_revision > {revision:UInt64}";

	private final Client client;
	private final ClickHouseMutations mutations;
	private final ActorBuildProperties properties;

	/**
	 * Creates the cleanup.
	 *
	 * @param client the default ClickHouse client
	 * @param mutations runs the deletes and waits for them
	 * @param properties the reader lifetime that sets how long a superseded version is kept
	 */
	public VersionCleanup(Client client, ClickHouseMutations mutations, ActorBuildProperties properties) {
		this.client = client;
		this.mutations = mutations;
		this.properties = properties;
	}

	/**
	 * Removes the unusable versions of one kind, in bounded batches.
	 *
	 * @param projectId the project
	 * @param actorKind the actor kind
	 * @param publishedRevision reads the published revision; called before every batch, so a batch never acts on a
	 *                          revision that has since moved
	 * @param now the current time, which the reader lifetime is measured from
	 */
	public void cleanup(UUID projectId, String actorKind, LongSupplier publishedRevision, Instant now) {
		removeUnpublished(projectId, actorKind, publishedRevision);
		removeSuperseded(projectId, actorKind, publishedRevision, now);
	}

	private void removeUnpublished(UUID projectId, String actorKind, LongSupplier publishedRevision) {
		while (true) {
			long published = publishedRevision.getAsLong();
			List<String> actors = actorIds(ABOVE_PUBLISHED_ACTORS, Map.of("projectId", projectId.toString(),
				"actorKind", actorKind, "revision", published, "limit", ACTORS_PER_PAGE));
			if (actors.isEmpty()) {
				return;
			}
			mutations.run(DELETE_ABOVE_PUBLISHED, Map.of("projectId", projectId.toString(), "actorKind", actorKind,
				"actorIds", actors, "revision", published));
		}
	}

	private void removeSuperseded(UUID projectId, String actorKind, LongSupplier publishedRevision, Instant now) {
		long cutoffMillis = now.minus(properties.readerLifetime()).toEpochMilli();
		String after = "";
		while (true) {
			long published = publishedRevision.getAsLong();
			List<String> actors = actorIds(ACTOR_PAGE, Map.of("projectId", projectId.toString(), "actorKind", actorKind,
				"after", after, "revision", published, "limit", ACTORS_PER_PAGE));
			if (actors.isEmpty()) {
				return;
			}
			after = actors.getLast();
			List<Version> versions = readVersions(projectId, actorKind, actors, published);
			List<Version> removable = removable(versions, cutoffMillis);
			for (int start = 0; start < removable.size(); start += VERSIONS_PER_DELETE) {
				List<Version> chunk = removable.subList(start, Math.min(start + VERSIONS_PER_DELETE, removable.size()));
				mutations.run(deleteStatement(chunk), deleteParameters(projectId, actorKind, chunk));
			}
		}
	}

	private List<String> actorIds(String statement, Map<String, Object> parameters) {
		List<String> actors = new ArrayList<>();
		for (GenericRecord record : client.queryAll(statement, parameters)) {
			actors.add(record.getString("actor_id"));
		}
		return actors;
	}

	private List<Version> readVersions(UUID projectId, String actorKind, List<String> actors, long published) {
		List<Version> versions = new ArrayList<>();
		for (GenericRecord record : client.queryAll(VERSIONS_OF_ACTORS, Map.of("projectId", projectId.toString(),
			"actorKind", actorKind, "actorIds", actors, "revision", published))) {
			versions.add(new Version(record.getString("actor_id"), record.getString("scope_name"),
				record.getString("partition_key"), record.getLong("started_ms"), record.getLong("publish_revision"),
				record.getLong("superseded_flag") == 1, record.getLong("written_ms")));
		}
		return versions;
	}

	/**
	 * Chooses the versions a reader can no longer need. Within one session, the newest version decides: when it was
	 * written before the cutoff, every older version goes, and a newest tombstone goes too.
	 *
	 * @param versions the versions at or below the published revision, for a page of actors
	 * @param cutoffMillis versions superseded after this instant are kept
	 * @return the versions to remove
	 */
	static List<Version> removable(List<Version> versions, long cutoffMillis) {
		Map<SessionKey, List<Version>> bySession = new HashMap<>();
		for (Version version : versions) {
			bySession.computeIfAbsent(version.sessionKey(), (key) -> new ArrayList<>()).add(version);
		}
		List<Version> removable = new ArrayList<>();
		for (List<Version> session : bySession.values()) {
			session.sort(Comparator.comparingLong(Version::revision).reversed());
			Version newest = session.getFirst();
			if (newest.writtenMillis() >= cutoffMillis) {
				continue;
			}
			removable.addAll(session.subList(1, session.size()));
			if (newest.superseded()) {
				removable.add(newest);
			}
		}
		return removable;
	}

	/**
	 * Builds the delete for a chunk of versions: one predicate per version, each naming the version's full key and
	 * revision so no other version is touched.
	 *
	 * @param chunk the versions to delete
	 * @return the statement, with a named parameter for every value
	 */
	private static String deleteStatement(List<Version> chunk) {
		StringBuilder predicates = new StringBuilder();
		for (int index = 0; index < chunk.size(); index++) {
			if (index > 0) {
				predicates.append(" OR ");
			}
			predicates.append("(actor_id = {actorId").append(index).append(":String} AND toString(scope) = {scope")
				.append(index).append(":String} AND partition_key = {partition").append(index)
				.append(":String} AND started_at = fromUnixTimestamp64Milli({started").append(index)
				.append(":Int64}) AND publish_revision = {revision").append(index).append(":UInt64})");
		}
		return "ALTER TABLE actor_sessions DELETE WHERE project_id = {projectId:UUID} "
			+ "AND actor_kind = {actorKind:String} AND (" + predicates + ")";
	}

	private static Map<String, Object> deleteParameters(UUID projectId, String actorKind, List<Version> chunk) {
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("actorKind", actorKind);
		for (int index = 0; index < chunk.size(); index++) {
			Version version = chunk.get(index);
			parameters.put("actorId" + index, version.actorId());
			parameters.put("scope" + index, version.scope());
			parameters.put("partition" + index, version.partitionKey());
			parameters.put("started" + index, version.startMillis());
			parameters.put("revision" + index, version.revision());
		}
		return parameters;
	}

	/**
	 * One stored version, reduced to what the cleanup decides on.
	 *
	 * @param actorId the actor
	 * @param scope the scope name the version counts at
	 * @param partitionKey the partition, or the empty string at actor scope
	 * @param startMillis the session start in epoch milliseconds
	 * @param revision the revision the version was written at
	 * @param superseded whether the version is a tombstone
	 * @param writtenMillis when the version was written, in epoch milliseconds
	 */
	record Version(String actorId, String scope, String partitionKey, long startMillis, long revision,
		boolean superseded, long writtenMillis) {

		SessionKey sessionKey() {
			return new SessionKey(actorId, scope, partitionKey, startMillis);
		}
	}

	private record SessionKey(String actorId, String scope, String partitionKey, long startMillis) {
	}
}

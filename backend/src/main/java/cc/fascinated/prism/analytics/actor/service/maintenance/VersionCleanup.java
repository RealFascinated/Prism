package cc.fascinated.prism.analytics.actor.service.maintenance;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.clickhouse.maintenance.ClickHouseMutations;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;
import org.springframework.stereotype.Service;

/**
 * Removes session versions that no reader can use. Versions above the published revision belong to publications that
 * failed before their commit and are removed first. For each session the anchor is its newest version written before
 * the reader lifetime ended: no reader lives that long, so a reader pinned at or above the anchor sees the anchor or a
 * newer version, and every version below the anchor is removed. The anchor stays unless it is the session's newest
 * version and a tombstone, in which case the session reads as absent and the anchor goes too. Versions above the
 * anchor are kept, so an open session that is rewritten on every pass keeps only its anchor and the versions written
 * since. A session with no version written before the cutoff keeps all of its versions.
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
	private static final String REMOVABLE_VERSIONS = """
		SELECT actor_id, toString(scope) AS scope_name, partition_key,
			toUnixTimestamp64Milli(started_at) AS started_ms, publish_revision
		FROM (
			SELECT actor_id, scope, partition_key, started_at,
				groupArray(publish_revision) AS revisions,
				max(publish_revision) AS newest_revision,
				maxIf(publish_revision, toUnixTimestamp64Milli(written_at) < {cutoff:Int64}) AS anchor_revision,
				argMax(toUInt64(superseded), publish_revision) AS newest_superseded
			FROM actor_sessions
			WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String}
				AND publish_revision <= {revision:UInt64}
			GROUP BY actor_id, scope, partition_key, started_at
		)
		ARRAY JOIN revisions AS publish_revision
		WHERE (publish_revision < anchor_revision
				OR (publish_revision = anchor_revision AND anchor_revision = newest_revision AND newest_superseded = 1))
		ORDER BY actor_id, scope_name, partition_key, started_ms, publish_revision
		LIMIT {limit:UInt64}""";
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
		while (true) {
			long published = publishedRevision.getAsLong();
			List<Version> removable = readRemovable(projectId, actorKind, published, cutoffMillis);
			if (removable.isEmpty()) {
				return;
			}
			mutations.run(DELETE_VERSIONS, deleteParameters(projectId, actorKind, removable));
		}
	}

	private List<String> actorIds(String statement, Map<String, Object> parameters) {
		List<String> actors = new ArrayList<>();
		for (GenericRecord record : client.queryAll(statement, parameters, ClickHouseQuerySettings.withoutStatistics())) {
			actors.add(record.getString("actor_id"));
		}
		return actors;
	}

	private List<Version> readRemovable(UUID projectId, String actorKind, long published, long cutoffMillis) {
		List<Version> removable = new ArrayList<>();
		for (GenericRecord record : client.queryAll(REMOVABLE_VERSIONS, Map.of("projectId", projectId.toString(),
			"actorKind", actorKind, "revision", published, "cutoff", cutoffMillis, "limit", VERSIONS_PER_DELETE),
			ClickHouseQuerySettings.withoutStatistics())) {
			removable.add(new Version(record.getString("actor_id"), record.getString("scope_name"),
				record.getString("partition_key"), record.getLong("started_ms"), record.getLong("publish_revision")));
		}
		return removable;
	}

	private static final String DELETE_VERSIONS = "ALTER TABLE actor_sessions DELETE WHERE "
		+ "project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND (actor_id, toString(scope), partition_key, toUnixTimestamp64Milli(started_at), publish_revision) IN "
		+ "arrayZip({actorIds:Array(String)}, {scopes:Array(String)}, {partitions:Array(String)}, "
		+ "{starts:Array(Int64)}, {revisions:Array(UInt64)})";

	/**
	 * Builds the parameters of the delete for a chunk of versions. Each field of a version is one array parameter, so the
	 * request carries a fixed number of form fields however many versions it names; the arrays are zipped back into one
	 * tuple per version in the statement, which names the version's full key and revision so no other version is touched.
	 */
	private static Map<String, Object> deleteParameters(UUID projectId, String actorKind, List<Version> chunk) {
		return Map.of("projectId", projectId.toString(), "actorKind", actorKind,
			"actorIds", chunk.stream().map(Version::actorId).toList(),
			"scopes", chunk.stream().map(Version::scope).toList(),
			"partitions", chunk.stream().map(Version::partitionKey).toList(),
			"starts", chunk.stream().map(Version::startMillis).toList(),
			"revisions", chunk.stream().map(Version::revision).toList());
	}

	/**
	 * One stored version the cleanup will remove.
	 *
	 * @param actorId the actor
	 * @param scope the scope name the version counts at
	 * @param partitionKey the partition, or the empty string at actor scope
	 * @param startMillis the session start in epoch milliseconds
	 * @param revision the revision the version was written at
	 */
	record Version(String actorId, String scope, String partitionKey, long startMillis, long revision) {
	}
}

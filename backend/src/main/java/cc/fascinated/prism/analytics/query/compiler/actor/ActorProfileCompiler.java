package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.actor.service.ActorRulesValidator;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.common.exception.ApiException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Compiles the lookup of one actor's trait profile: the newest retained {@code prism.actor_traits} snapshot of the
 * actor. A snapshot replaces the whole profile, so the lookup selects one snapshot entirely and never merges keys
 * from several, and a removed trait is simply absent from the answer.
 */
@Component
public class ActorProfileCompiler {

	/** The column holding the timestamp of the chosen snapshot, in epoch milliseconds. */
	public static final String OBSERVED_AT_COLUMN = "observed_at_ms";

	/** The column holding the chosen snapshot's properties as JSON text. */
	public static final String TRAITS_COLUMN = "traits";

	/** The column counting the snapshots that matched; zero means the actor has no retained profile. */
	public static final String MATCHED_COLUMN = "matched";

	/**
	 * Orders the candidate snapshots: the newest event time wins, then the newest revision, then the payload. The payload
	 * is compared as its key/value pairs sorted by key, because the text of a JSON column can list the same keys in a
	 * different order depending on how its rows were stored, which would make a tie depend on the insert order.
	 */
	private static final String SNAPSHOT_ORDER = "(timestamp, toString(properties.trait_revision), "
		+ "toString(arraySort(JSONExtractKeysAndValuesRaw(toString(properties)))))";

	private final IngestProperties ingestProperties;

	public ActorProfileCompiler(IngestProperties ingestProperties) {
		this.ingestProperties = ingestProperties;
	}

	/**
	 * Builds the lookup of an actor's profile as of an instant. The caller has already resolved the project from the
	 * session and checked that the kind is enabled.
	 *
	 * <p>The lookup only sees snapshots whose retention has not run out at the current time, using the same
	 * {@code timestamp + retention_days} rule as the table's TTL, so an expired snapshot that a merge has not removed
	 * yet is still not returned.
	 *
	 * @param projectId the project the snapshot must belong to
	 * @param kind      the actor kind, which the snapshot must carry
	 * @param actorId   the actor's id within the kind, compared exactly
	 * @param asOf      the latest event time that counts, already capped at the current time by the caller
	 * @return the SQL, its parameters and the result row shape
	 * @throws ApiException 400 {@code invalid_actor_profile} when the id is empty or longer than an ingested string
	 */
	public CompiledActorProfile compile(UUID projectId, String kind, String actorId, Instant asOf) {
		if (actorId.isEmpty() || actorId.length() > ingestProperties.maxStringLength()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_actor_profile",
				"id must be 1 to " + ingestProperties.maxStringLength() + " characters");
		}
		String sql = "SELECT toUnixTimestamp64Milli(argMax(timestamp, " + SNAPSHOT_ORDER + ")) AS " + OBSERVED_AT_COLUMN
			+ ", argMax(toString(properties), " + SNAPSHOT_ORDER + ") AS " + TRAITS_COLUMN
			+ ", toInt64(count()) AS " + MATCHED_COLUMN + "\n"
			+ "FROM events\n"
			+ "WHERE project_id = {projectId:UUID}\n"
			+ "  AND actor_kind = {actorKind:String}\n"
			+ "  AND cityHash64(actor_id) = cityHash64({actorId:String})\n"
			+ "  AND actor_id = {actorId:String}\n"
			+ "  AND event_name = {eventName:String}\n"
			+ "  AND timestamp <= fromUnixTimestamp64Milli({asOfMillis:Int64})\n"
			+ "  AND timestamp + toIntervalDay(retention_days) > now64(3)";
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("actorKind", kind);
		parameters.put("actorId", actorId);
		parameters.put("eventName", ActorRulesValidator.RESERVED_TRAITS_EVENT);
		parameters.put("asOfMillis", asOf.toEpochMilli());
		return new CompiledActorProfile(sql, parameters);
	}

	/**
	 * Builds the lookup of the newest retained snapshot of many actors at once, one row per actor that has one. The
	 * snapshot is chosen the same way {@link #compile} chooses it, so a batch and a single lookup always agree.
	 *
	 * @param projectId the project the snapshots must belong to
	 * @param kind      the actor kind, which the snapshots must carry
	 * @param actorIds  the actors' ids within the kind, compared exactly
	 * @param asOf      the latest event time that counts, already capped at the current time by the caller
	 * @return the SQL with one row per actor holding {@link #TRAITS_COLUMN} and the actor's id as {@code actor_id}
	 */
	public CompiledActorProfile compileLatestTraits(UUID projectId, String kind, List<String> actorIds, Instant asOf) {
		String sql = "SELECT actor_id, argMax(toString(properties), " + SNAPSHOT_ORDER + ") AS " + TRAITS_COLUMN + "\n"
			+ "FROM events\n"
			+ "WHERE project_id = {projectId:UUID}\n"
			+ "  AND actor_kind = {actorKind:String}\n"
			+ "  AND actor_id IN {actorIds:Array(String)}\n"
			+ "  AND event_name = {eventName:String}\n"
			+ "  AND timestamp <= fromUnixTimestamp64Milli({asOfMillis:Int64})\n"
			+ "  AND timestamp + toIntervalDay(retention_days) > now64(3)\n"
			+ "GROUP BY actor_id";
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("actorKind", kind);
		parameters.put("actorIds", actorIds);
		parameters.put("eventName", ActorRulesValidator.RESERVED_TRAITS_EVENT);
		parameters.put("asOfMillis", asOf.toEpochMilli());
		return new CompiledActorProfile(sql, parameters);
	}
}

package cc.fascinated.prism.analytics.actor.engine;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Which stored rows make up one published state of an actor kind. The documents of a generation are complete; the
 * changes published since replace them place by place.
 *
 * @param build             the replay everything comes from
 * @param generation        the documents a reader starts from
 * @param recentGenerations the changed documents that belong to them
 * @param readableFrom      the oldest revision that can still be read
 * @param revision          the published revision that is read
 * @param voidedRevisions   attempts that may have left rows without being published
 * @param floorDay          the oldest day that is kept, in days since the epoch
 * @param ingestCursor      the last ingest group the published revision contains
 * @param routedNames       the names whose actors the stored counts take for those of a partition
 */
public record ActorPins(long build, long generation, List<Long> recentGenerations, long readableFrom, long revision,
	List<Long> voidedRevisions, int floorDay, long ingestCursor, RoutedNames routedNames) {

	/** The kind itself, for tables no version applies to. */
	public static final String KIND = "project_id = {projectId:UUID} AND actor_kind = {actorKind:String}";
	/** The documents a reader starts from. */
	public static final String BASE = "generation = {generation:UInt64} AND " + KIND;
	/** The changed documents. */
	public static final String RECENT = "generation IN {recentGenerations:Array(UInt64)} AND " + KIND
		+ " AND revision <= {revision:UInt64} AND NOT has({voidedRevisions:Array(UInt64)}, revision)";
	/** What tells the documents of a kind apart. */
	public static final String PLACE = "actor_id, scope, partition_key, own_partition";

	/**
	 * Selects the published version of every document: its newest change, or the complete one when it did not change.
	 *
	 * @param key           {@link #PLACE}, or fewer columns when the condition leaves one place per actor
	 * @param columns       the wanted columns of {@code actor_history}
	 * @param recentColumns the same columns of {@code actor_recent}
	 * @param condition     limits the places, as {@code " AND ..."} or empty
	 * @param unchangedOnly limits only the documents that did not change, in the same form
	 * @return the statement, open for another condition on the changed documents at its end
	 */
	public static String newest(String key, String columns, String recentColumns, String condition, String unchangedOnly) {
		String recent = " FROM actor_recent WHERE " + RECENT + condition;
		return "SELECT " + columns + " FROM actor_history WHERE " + BASE + condition + unchangedOnly + " AND (" + key
			+ ") NOT IN (SELECT " + key + recent + ") UNION ALL SELECT " + recentColumns + recent + " AND (" + key
			+ ", revision) IN (SELECT " + key + ", max(revision)" + recent + " GROUP BY " + key + ")";
	}

	/**
	 * @param projectId the project
	 * @param kind      the actor kind
	 * @return a new map with every parameter the filters of this class use
	 */
	public Map<String, Object> parameters(UUID projectId, String kind) {
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("actorKind", kind);
		parameters.put("generation", generation);
		parameters.put("recentGenerations", recentGenerations);
		parameters.put("revision", revision);
		parameters.put("voidedRevisions", voidedRevisions);
		parameters.put("ingestCursor", ingestCursor);
		return parameters;
	}

	/**
	 * @param publishedRevision an older revision
	 * @return the same rows read as of that revision
	 */
	public ActorPins at(long publishedRevision) {
		return new ActorPins(build, generation, recentGenerations, readableFrom, publishedRevision, voidedRevisions,
			floorDay, ingestCursor, routedNames);
	}

	/**
	 * @param publishedRevision a revision an earlier answer was read at
	 * @return whether it can still be read
	 */
	public boolean holds(long publishedRevision) {
		return publishedRevision >= readableFrom && publishedRevision <= revision;
	}

	/**
	 * @return the oldest day that is kept
	 */
	public LocalDate floor() {
		return LocalDate.ofEpochDay(floorDay);
	}
}

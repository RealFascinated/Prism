package cc.fascinated.prism.analytics.actor.service;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Writes the activity names of a published kind to {@code actor_activity_names}, which gates what {@code actor_day}
 * stores. Names the previous revision made active but this one drops are written inactive, so the gate follows the
 * rules that are in force.
 */
@Component
public class ActorActivityNames {

	/**
	 * The event name that stands for every event. A kind whose rules list no activity counts all of them, and a name
	 * that no event can carry keeps that case apart from a named activity.
	 */
	public static final String EVERY_EVENT = "";

	private static final String ACTIVE_NAMES_QUERY = "SELECT event_name FROM actor_activity_names "
		+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "GROUP BY event_name HAVING argMax(active, revision) = 1";
	private static final String WRITE_NAMES = "INSERT INTO actor_activity_names (project_id, actor_kind, event_name, "
		+ "revision, active) "
		+ "SELECT {projectId:UUID}, {actorKind:String}, arrayJoin({addedNames:Array(String)}), {revision:UInt64}, 1 "
		+ "UNION ALL SELECT {projectId:UUID}, {actorKind:String}, arrayJoin({removedNames:Array(String)}), "
		+ "{revision:UInt64}, 0";

	private final Client client;

	/**
	 * Creates the writer.
	 *
	 * @param client the default ClickHouse client
	 */
	public ActorActivityNames(Client client) {
		this.client = client;
	}

	/**
	 * Makes the rules' activity the active names of a kind at the given revision.
	 *
	 * @param projectId the project
	 * @param kind the kind the rules belong to
	 * @param revision the published revision, which must be higher than any earlier revision of the kind
	 * @param rules the published rules
	 */
	public void publish(UUID projectId, String kind, long revision, ActorRules rules) {
		Set<String> names = rules.activity().isEmpty()
			? Set.of(EVERY_EVENT) : new LinkedHashSet<>(rules.activity());
		List<String> removed = activeNames(projectId, kind).stream()
			.filter((previous) -> !names.contains(previous))
			.toList();
		write(projectId, kind, revision, List.copyOf(names), removed);
	}

	private Set<String> activeNames(UUID projectId, String kind) {
		Set<String> names = new LinkedHashSet<>();
		List<GenericRecord> records = client.queryAll(ACTIVE_NAMES_QUERY,
			Map.of("projectId", projectId.toString(), "actorKind", kind));
		for (GenericRecord record : records) {
			names.add(record.getString("event_name"));
		}
		return names;
	}

	/**
	 * Writes every active name and every deactivated one in one insert.
	 *
	 * @param projectId the project
	 * @param kind the actor kind
	 * @param revision the published revision
	 * @param addedNames the names that are active at this revision
	 * @param removedNames the names that were active before and are not now
	 */
	private void write(UUID projectId, String kind, long revision, List<String> addedNames, List<String> removedNames) {
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("actorKind", kind);
		parameters.put("revision", revision);
		parameters.put("addedNames", addedNames);
		parameters.put("removedNames", removedNames);
		client.execute(WRITE_NAMES, parameters).join();
	}
}

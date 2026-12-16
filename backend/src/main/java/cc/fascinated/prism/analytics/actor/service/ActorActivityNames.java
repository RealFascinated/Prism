package cc.fascinated.prism.analytics.actor.service;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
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
	private static final String WRITE_NAME = "INSERT INTO actor_activity_names "
		+ "SELECT {projectId:UUID}, {actorKind:String}, {eventName:String}, {revision:UInt64}, {active:UInt8}";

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
		for (String name : names) {
			write(projectId, kind, name, revision, true);
		}
		for (String previous : activeNames(projectId, kind)) {
			if (!names.contains(previous)) {
				write(projectId, kind, previous, revision, false);
			}
		}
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

	private void write(UUID projectId, String kind, String eventName, long revision, boolean active) {
		client.execute(WRITE_NAME, Map.of("projectId", projectId.toString(), "actorKind", kind,
			"eventName", eventName, "revision", revision, "active", active ? 1 : 0)).join();
	}
}

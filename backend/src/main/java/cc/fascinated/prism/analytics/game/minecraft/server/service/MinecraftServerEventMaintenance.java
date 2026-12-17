package cc.fascinated.prism.analytics.game.minecraft.server.service;

import com.clickhouse.client.api.Client;
import cc.fascinated.prism.analytics.clickhouse.maintenance.ClickHouseMutations;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The raw events a Minecraft server sent, found by the {@code server} property. Traits and votes are events too, so the
 * same statement covers them. The predicate reads the native JSON subcolumn and adds no index, because the cost is
 * measured before any is added.
 */
@Component
public class MinecraftServerEventMaintenance {

	private static final String EVENT_CONDITION = "project_id = {projectId:UUID} AND properties.server = {serverId:String}";

	private final Client client;
	private final ClickHouseMutations mutations;

	public MinecraftServerEventMaintenance(Client client, ClickHouseMutations mutations) {
		this.client = client;
		this.mutations = mutations;
	}

	/**
	 * Deletes the events a server sent in a project. Waits until the mutation has finished on every replica, so a count
	 * after the call sees the result. Safe to repeat.
	 *
	 * @param projectId the project
	 * @param serverId the server's ID
	 */
	public void deleteEvents(UUID projectId, UUID serverId) {
		mutations.run("ALTER TABLE events DELETE WHERE " + EVENT_CONDITION, parameters(projectId, serverId));
	}

	/**
	 * Counts the events a server sent in a project.
	 *
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @return the number of remaining events
	 */
	public long countEvents(UUID projectId, UUID serverId) {
		return client.queryAll("SELECT count() AS total FROM events WHERE " + EVENT_CONDITION,
			parameters(projectId, serverId)).getFirst().getLong("total");
	}

	private static Map<String, Object> parameters(UUID projectId, UUID serverId) {
		return Map.of("projectId", projectId.toString(), "serverId", serverId.toString());
	}
}

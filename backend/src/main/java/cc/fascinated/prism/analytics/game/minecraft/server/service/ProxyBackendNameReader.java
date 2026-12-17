package cc.fascinated.prism.analytics.game.minecraft.server.service;

import com.clickhouse.client.api.Client;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Reads the proxy backend names players were routed to, from the proxy's player events. Session partitions carry the
 * registered server or the unknown-server key, never the name, so the raw name is read here for the unlinked list.
 */
@Component
public class ProxyBackendNameReader {

	private static final String BACKEND_NAMES = "SELECT DISTINCT name FROM ("
		+ "SELECT JSONExtractString(toJSONString(properties), 'to_server') AS name FROM events "
		+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND event_name IN ('network.join', 'network.switch') "
		+ "UNION ALL "
		+ "SELECT JSONExtractString(toJSONString(properties), 'from_server') AS name FROM events "
		+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND event_name IN ('network.switch', 'network.quit')"
		+ ") WHERE name != '' ORDER BY name";

	private final Client client;

	/**
	 * Creates the reader.
	 *
	 * @param client the default ClickHouse client
	 */
	public ProxyBackendNameReader(Client client) {
		this.client = client;
	}

	/**
	 * Lists every backend name a proxy reported for a project's players, whether or not a server links to it.
	 *
	 * @param projectId the project, from the authenticated session
	 * @param actorKind the actor kind of the players
	 * @return the distinct names, in order
	 */
	public List<String> namesOf(UUID projectId, String actorKind) {
		return client.queryAll(BACKEND_NAMES, Map.of("projectId", projectId.toString(), "actorKind", actorKind))
			.stream().map((record) -> record.getString("name")).toList();
	}
}

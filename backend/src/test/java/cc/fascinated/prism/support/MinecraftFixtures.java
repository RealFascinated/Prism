package cc.fascinated.prism.support;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Inserts Minecraft server rows straight into the database, for tests that need a registered server without going
 * through the registration API.
 */
public final class MinecraftFixtures {

	/**
	 * Inserts a registered Paper server with its proxy link and archive state.
	 *
	 * @param jdbcTemplate used to insert the row
	 * @param projectId the project the server belongs to
	 * @param name the server name
	 * @param proxyId the proxy the server sits behind, or {@code null} for none
	 * @param proxyBackend the backend name the proxy routes to, or {@code null} for none
	 * @param archivedAt when the server was archived, or {@code null} for a live server
	 * @return the new server id
	 */
	public static UUID insertServer(JdbcTemplate jdbcTemplate, UUID projectId, String name, UUID proxyId,
		String proxyBackend, Instant archivedAt) {
		UUID serverId = UUID.randomUUID();
		jdbcTemplate.update("INSERT INTO minecraft_servers (project_id, id, name, software, plugin_version, game_version, "
				+ "first_seen, last_seen, archived_at, proxy_id, proxy_backend, position) "
				+ "VALUES (?, ?, ?, 'paper', '1.0.0', '1.21.4', now(), now(), ?, ?, ?, 0)",
			projectId, serverId, name, archivedAt == null ? null : Timestamp.from(archivedAt), proxyId, proxyBackend);
		return serverId;
	}
}

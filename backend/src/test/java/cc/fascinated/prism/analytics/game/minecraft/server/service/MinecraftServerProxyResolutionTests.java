package cc.fascinated.prism.analytics.game.minecraft.server.service;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class MinecraftServerProxyResolutionTests extends IntegrationTestBase {

	@Autowired
	private MinecraftServerService serverService;

	@Test
	void linkedBackendNameResolvesToItsServer() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
		UUID serverId = insertServer(projectId, "lobby", UUID.randomUUID(), "lobby", null);

		assertThat(serverService.resolveProxyBackend(projectId, "lobby")).contains(serverId);
	}

	@Test
	void unlinkedBackendNameResolvesToNothing() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
		insertServer(projectId, "lobby", UUID.randomUUID(), "lobby", null);

		assertThat(serverService.resolveProxyBackend(projectId, "survival")).isEmpty();
	}

	@Test
	void sharedBackendNameResolvesToNothing() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
		insertServer(projectId, "lobby-a", UUID.randomUUID(), "lobby", null);
		insertServer(projectId, "lobby-b", UUID.randomUUID(), "lobby", null);

		assertThat(serverService.resolveProxyBackend(projectId, "lobby")).isEmpty();
	}

	@Test
	void sameBackendNameInAnotherProjectIsNotReturned() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
		UUID otherProjectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
		UUID otherServerId = insertServer(otherProjectId, "lobby", UUID.randomUUID(), "lobby", null);

		assertThat(serverService.resolveProxyBackend(projectId, "lobby")).isEmpty();
		assertThat(serverService.resolveProxyBackend(otherProjectId, "lobby")).contains(otherServerId);
	}

	@Test
	void archivedServerStillResolves() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
		UUID serverId = insertServer(projectId, "lobby", UUID.randomUUID(), "lobby", Instant.now());

		assertThat(serverService.resolveProxyBackend(projectId, "lobby")).contains(serverId);
	}

	/**
	 * Inserts a registered server straight into the database, since the registration writes come in a later step.
	 *
	 * @return the server ID
	 */
	private UUID insertServer(UUID projectId, String name, UUID proxyId, String proxyBackend, Instant archivedAt) {
		UUID serverId = UUID.randomUUID();
		jdbcTemplate.update("INSERT INTO minecraft_servers (project_id, id, name, software, plugin_version, game_version, "
				+ "first_seen, last_seen, archived_at, proxy_id, proxy_backend) "
				+ "VALUES (?, ?, ?, 'paper', '1.0.0', '1.21.4', now(), now(), ?, ?, ?)",
			projectId, serverId, name, archivedAt == null ? null : Timestamp.from(archivedAt), proxyId, proxyBackend);
		return serverId;
	}
}

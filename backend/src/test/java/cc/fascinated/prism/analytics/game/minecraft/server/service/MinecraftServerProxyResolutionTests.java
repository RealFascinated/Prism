package cc.fascinated.prism.analytics.game.minecraft.server.service;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.MinecraftFixtures;
import cc.fascinated.prism.support.ProjectFixtures;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class MinecraftServerProxyResolutionTests extends IntegrationTestBase {

	@Autowired
	private MinecraftServerService serverService;

	@Test
	void resolvesLinkedAndArchivedServersButNotUnlinkedNames() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
		UUID serverId = MinecraftFixtures.insertServer(jdbcTemplate, projectId, "lobby", UUID.randomUUID(), "lobby", null);
		UUID archivedProjectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
		UUID archivedServerId = MinecraftFixtures.insertServer(jdbcTemplate, archivedProjectId, "lobby", UUID.randomUUID(), "lobby", Instant.now());

		assertThat(serverService.routedNames(projectId)).containsEntry("lobby", serverId);
		assertThat(serverService.routedNames(archivedProjectId)).containsEntry("lobby", archivedServerId);
	}

	@Test
	void sharedBackendNameResolvesToNothing() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
		MinecraftFixtures.insertServer(jdbcTemplate, projectId, "lobby-a", UUID.randomUUID(), "lobby", null);
		MinecraftFixtures.insertServer(jdbcTemplate, projectId, "lobby-b", UUID.randomUUID(), "lobby", null);

		assertThat(serverService.routedNames(projectId)).isEmpty();
	}

	@Test
	void sameBackendNameInAnotherProjectIsNotReturned() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
		UUID otherProjectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
		UUID otherServerId = MinecraftFixtures.insertServer(jdbcTemplate, otherProjectId, "lobby", UUID.randomUUID(), "lobby", null);

		assertThat(serverService.routedNames(projectId)).isEmpty();
		assertThat(serverService.routedNames(otherProjectId)).containsEntry("lobby", otherServerId);
	}
}

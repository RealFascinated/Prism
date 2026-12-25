package cc.fascinated.prism.analytics.game.minecraft.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.McpTestClient;
import cc.fascinated.prism.support.McpTestClient.ToolResult;
import cc.fascinated.prism.support.MinecraftFixtures;
import cc.fascinated.prism.support.ProjectFixtures;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ListServersToolTests extends IntegrationTestBase {

	private McpTestClient mcp;
	private Account owner;
	private UUID orgId;
	private UUID minecraftProjectId;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		mcp = new McpTestClient(port);
		owner = accounts().signUp();
		orgId = accounts().createOrg(owner);
		minecraftProjectId = ProjectFixtures.createProject(owner, orgId, "Network", "network", null, "minecraft");
	}

	@Test
	void listsOnlyTheActiveServersOfTheProject() throws Exception {
		UUID lobby = MinecraftFixtures.insertServer(jdbcTemplate, minecraftProjectId, "lobby", null, null, null);
		MinecraftFixtures.insertServer(jdbcTemplate, minecraftProjectId, "old-survival", null, null, Instant.now());
		UUID otherProjectId = ProjectFixtures.createProject(owner, orgId, "other", "other", null, "minecraft");
		UUID otherProjectServer = MinecraftFixtures.insertServer(jdbcTemplate, otherProjectId, "other-network", null, null,
			null);
		String token = accounts().createAccessToken(owner, "t-" + UUID.randomUUID(), "[\"dashboards:read\"]", null);

		ToolResult result = mcp.call(token, "list_servers", Map.of("project", minecraftProjectId.toString()));

		assertThat(result.isError()).as(result.text()).isFalse();
		assertThat(result.text()).contains(lobby.toString(), "\"name\":\"lobby\"", "\"software\":\"paper\"")
			.doesNotContain("old-survival", otherProjectServer.toString());
	}
}

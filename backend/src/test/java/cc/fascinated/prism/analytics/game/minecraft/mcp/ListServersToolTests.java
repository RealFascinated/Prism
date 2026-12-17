package cc.fascinated.prism.analytics.game.minecraft.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.McpTestClient;
import cc.fascinated.prism.support.McpTestClient.ToolResult;
import cc.fascinated.prism.support.ProjectFixtures;
import java.sql.Timestamp;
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
		Reply created = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Network\",\"slug\":\"network\",\"type\":\"minecraft\"}");
		assertThat(created.status()).isEqualTo(201);
		minecraftProjectId = UUID.fromString(created.body().get("id").asString());
	}

	@Test
	void listsOnlyTheActiveServersOfTheProject() throws Exception {
		UUID lobby = insertServer(minecraftProjectId, "lobby", null);
		insertServer(minecraftProjectId, "old-survival", Instant.now());
		String token = accounts().createAccessToken(owner, "t-" + UUID.randomUUID(), "[\"dashboards:read\"]", null);

		ToolResult result = mcp.call(token, "list_servers", Map.of("project", minecraftProjectId.toString()));

		assertThat(result.isError()).as(result.text()).isFalse();
		assertThat(result.text()).contains(lobby.toString(), "\"name\":\"lobby\"", "\"software\":\"paper\"")
			.doesNotContain("old-survival");
	}

	@Test
	void aProjectThatIsNotMinecraftIsRefused() throws Exception {
		UUID webProjectId = ProjectFixtures.createProject(owner, orgId, "web");
		String token = accounts().createAccessToken(owner, "t-" + UUID.randomUUID(), "[\"dashboards:read\"]", null);

		ToolResult result = mcp.call(token, "list_servers", Map.of("project", webProjectId.toString()));

		assertThat(result.isError()).isTrue();
		assertThat(result.text()).contains("not a Minecraft project");
	}

	@Test
	void aProjectTheTokenCannotSeeIsRefused() throws Exception {
		Account outsider = accounts().signUp();
		UUID foreignProjectId = ProjectFixtures.createProject(outsider, accounts().createOrg(outsider), "other");
		String token = accounts().createAccessToken(owner, "t-" + UUID.randomUUID(), "[\"dashboards:read\"]", null);

		ToolResult result = mcp.call(token, "list_servers", Map.of("project", foreignProjectId.toString()));

		assertThat(result.isError()).isTrue();
		assertThat(result.text()).contains("Project not found");
	}

	/**
	 * Inserts a registered Paper server straight into the database, since the registration writes come in a later step.
	 *
	 * @return the server ID
	 */
	private UUID insertServer(UUID projectId, String name, Instant archivedAt) {
		UUID serverId = UUID.randomUUID();
		jdbcTemplate.update("INSERT INTO minecraft_servers (project_id, id, name, software, plugin_version, game_version, "
				+ "first_seen, last_seen, archived_at, proxy_id, proxy_backend) "
				+ "VALUES (?, ?, ?, 'paper', '1.0.0', '1.21.4', now(), now(), ?, NULL, NULL)",
			projectId, serverId, name, archivedAt == null ? null : Timestamp.from(archivedAt));
		return serverId;
	}
}

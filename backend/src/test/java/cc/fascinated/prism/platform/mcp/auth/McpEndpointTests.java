package cc.fascinated.prism.platform.mcp.auth;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.Problems;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.McpTestClient;
import cc.fascinated.prism.support.McpTestClient.ToolResult;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class McpEndpointTests extends IntegrationTestBase {

	private static final String TOKENS = "/api/v1/user/access-tokens";

	private McpTestClient mcp;
	private Account owner;
	private UUID orgId;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		mcp = new McpTestClient(port);
		owner = accounts().signUp();
		orgId = accounts().createOrg(owner);
	}

	private void assertUnauthorized(McpTestClient.Reply reply) {
		assertUnauthorized(reply, "invalid_token");
	}

	private void assertUnauthorized(McpTestClient.Reply reply, String code) {
		Problems.assertProblem(reply, 401, code, "Bearer");
	}

	@Test
	void missingTokenIsRejected() throws Exception {
		assertUnauthorized(mcp.rpc(null, "tools/list", Map.of()), "missing_token");
	}

	@Test
	void unknownTokenIsRejected() throws Exception {
		assertUnauthorized(mcp.rpc("prm_not-a-real-token", "tools/list", Map.of()));
		assertUnauthorized(mcp.rpc("not-prefixed", "tools/list", Map.of()));
	}

	@Test
	void revokedTokenIsRejected() throws Exception {
		Reply created = owner.client().post(TOKENS, "{\"name\":\"gone\",\"scopes\":[\"dashboards:read\"]}");
		String token = created.body().get("token").asString();
		assertThat(mcp.rpc(token, "tools/list", Map.of()).status()).isEqualTo(200);

		String tokenId = created.body().get("accessToken").get("id").asString();
		assertThat(owner.client().delete(TOKENS + "/" + tokenId).status()).isEqualTo(204);

		assertUnauthorized(mcp.rpc(token, "tools/list", Map.of()));
	}

	@Test
	void expiredTokenIsRejected() throws Exception {
		String token = accounts().createAccessToken(owner, "token-" + UUID.randomUUID(), "[\"dashboards:read\"]", null);
		jdbcTemplate.update("UPDATE access_tokens SET expires_at = now() - interval '1 hour'");

		assertUnauthorized(mcp.rpc(token, "tools/list", Map.of()));
	}

	@Test
	void sessionCookieIsNotAccepted() throws Exception {
		String cookie = "SESSION=" + owner.client().cookie("SESSION");
		assertThat(owner.client().cookie("SESSION")).isNotNull();

		assertUnauthorized(mcp.rpc(null, cookie, "tools/list", Map.of()), "missing_token");
	}

	@Test
	void writeScopeImpliesRead() throws Exception {
		String token = accounts().createAccessToken(owner, "token-" + UUID.randomUUID(), "[\"dashboards:write\"]", null);

		assertThat(mcp.listToolNames(token)).contains("list_projects");
		assertThat(mcp.call(token, "list_projects", Map.of()).isError()).isFalse();
	}

	@Test
	void readTokenListsItsTools() throws Exception {
		assertThat(mcp.listToolNames(accounts().createAccessToken(owner, "token-" + UUID.randomUUID(), "[\"dashboards:read\"]", null))).containsExactlyInAnyOrder("list_projects",
			"list_event_names", "list_event_properties", "list_property_values", "list_dashboards", "get_dashboard",
			"list_revisions", "get_revision", "get_dashboard_schema", "get_dashboard_guide", "validate_dashboard",
			"preview_panel", "list_metrics", "list_metric_labels", "list_label_values", "list_metric_series",
			"get_metric_cardinality", "list_actor_kinds", "list_servers");
	}

	@Test
	void listProjectsReturnsTheUsersProjectsWithOrgAndRole() throws Exception {
		UUID web = ProjectFixtures.createProject(owner, orgId, "Web", "web", null);
		Account member = accounts().signUp();
		accounts().addOrgMember(orgId, member, "MEMBER");
		ProjectFixtures.addProjectMember(jdbcTemplate, web, orgId, member, "EDITOR");
		ProjectFixtures.createProject(owner, orgId, "Hidden", "hidden", null);
		String token = accounts().createAccessToken(member, "member", "[\"dashboards:read\"]", null);

		ToolResult result = mcp.call(token, "list_projects", Map.of());

		assertThat(result.isError()).isFalse();
		JsonNode projects = result.json();
		assertThat(projects).hasSize(1);
		assertThat(projects.get(0).get("id").asString()).isEqualTo(web.toString());
		assertThat(projects.get(0).get("name").asString()).isEqualTo("Web");
		assertThat(projects.get(0).get("type").asString()).isEqualTo("generic");
		assertThat(projects.get(0).get("orgName").asString()).isEqualTo("Acme");
		assertThat(projects.get(0).get("role").asString()).isEqualTo("EDITOR");
		assertThat(projects.get(0).get("internal").asBoolean()).isFalse();
		assertThat(projects.get(0).get("archived").asBoolean()).isFalse();
	}

	@Test
	void orgOwnerSeesEveryProjectAsAdmin() throws Exception {
		ProjectFixtures.createProject(owner, orgId, "Web", "web", null);
		ProjectFixtures.createProject(owner, orgId, "Api", "api", null);

		JsonNode projects = mcp.call(accounts().createAccessToken(owner, "token-" + UUID.randomUUID(), "[\"dashboards:read\"]", null), "list_projects", Map.of()).json();

		assertThat(projects).hasSize(2);
		assertThat(projects.get(0).get("name").asString()).isEqualTo("Api");
		assertThat(projects.get(0).get("role").asString()).isEqualTo("ADMIN");
	}

	@Test
	void projectRestrictionNarrowsTheList() throws Exception {
		UUID web = ProjectFixtures.createProject(owner, orgId, "Web", "web", null);
		ProjectFixtures.createProject(owner, orgId, "Api", "api", null);
		String token = accounts().createAccessToken(owner, "limited", "[\"dashboards:read\"]", "[\"" + web + "\"]");

		JsonNode projects = mcp.call(token, "list_projects", Map.of()).json();

		assertThat(projects).hasSize(1);
		assertThat(projects.get(0).get("id").asString()).isEqualTo(web.toString());
	}

	@Test
	void listProjectsReportsTheProjectType() throws Exception {
		var created = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Server\",\"slug\":\"server\",\"type\":\"minecraft\"}");
		assertThat(created.status()).isEqualTo(201);
		String token = accounts().createAccessToken(owner, "token-" + UUID.randomUUID(), "[\"dashboards:read\"]", null);

		JsonNode projects = mcp.call(token, "list_projects", Map.of()).json();

		JsonNode server = projects.valueStream()
			.filter((project) -> project.get("slug").asString().equals("server")).findFirst().orElseThrow();
		assertThat(server.get("type").asString()).isEqualTo("minecraft");
	}

	@Test
	void adminSeesTheInternalProjectAsReadOnly() throws Exception {
		Account admin = accounts().signUpAdmin();
		String token = accounts().createAccessToken(admin, "admin", "[\"dashboards:read\"]", null);

		List<String> internal = mcp.call(token, "list_projects", Map.of()).json().valueStream()
			.filter((project) -> project.get("internal").asBoolean())
			.map((project) -> project.get("role").asString()).toList();

		assertThat(internal).containsOnly("VIEWER");
	}
}

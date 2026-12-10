package cc.fascinated.prism.platform.mcp.auth;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.McpTestClient;
import cc.fascinated.prism.support.McpTestClient.ToolResult;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import tools.jackson.databind.JsonNode;

class McpEndpointTests extends IntegrationTestBase {

	private static final String TOKENS = "/api/v1/user/access-tokens";

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;

	private AccountFixtures accounts;
	private McpTestClient mcp;
	private Account owner;
	private UUID orgId;

	@BeforeEach
	void seed() throws Exception {
		accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		mcp = new McpTestClient(port);
		owner = accounts.signUp();
		orgId = accounts.createOrg(owner);
	}

	private String createToken(Account account, String name, String scopesJson, String projectIdsJson)
		throws Exception {
		Reply created = account.client().post(TOKENS, "{\"name\":\"" + name + "\",\"scopes\":" + scopesJson
			+ (projectIdsJson == null ? "" : ",\"projectIds\":" + projectIdsJson) + "}");
		assertThat(created.status()).isEqualTo(201);
		return created.body().get("token").asString();
	}

	private String createToken(String scopesJson) throws Exception {
		return createToken(owner, "token-" + UUID.randomUUID(), scopesJson, null);
	}

	private UUID createProject(String name, String slug) throws Exception {
		Reply project = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"" + name + "\",\"slug\":\"" + slug + "\"}");
		assertThat(project.status()).isEqualTo(201);
		return UUID.fromString(project.body().get("id").asString());
	}

	private void assertUnauthorized(McpTestClient.Reply reply) {
		assertUnauthorized(reply, "invalid_token");
	}

	private void assertUnauthorized(McpTestClient.Reply reply, String code) {
		assertThat(reply.status()).isEqualTo(401);
		assertThat(reply.wwwAuthenticate()).isEqualTo("Bearer");
		assertThat(reply.contentType()).startsWith("application/problem+json");
		assertThat(reply.json().get("code").asString()).isEqualTo(code);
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
		String token = createToken("[\"dashboards:read\"]");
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
		String token = createToken("[\"dashboards:write\"]");

		assertThat(mcp.listToolNames(token)).contains("list_projects");
		assertThat(mcp.call(token, "list_projects", Map.of()).isError()).isFalse();
	}

	@Test
	void readTokenListsItsTools() throws Exception {
		assertThat(mcp.listToolNames(createToken("[\"dashboards:read\"]"))).containsExactlyInAnyOrder("list_projects",
			"list_event_names", "list_event_properties", "list_property_values", "list_dashboards", "get_dashboard",
			"list_revisions", "get_revision", "get_dashboard_schema", "get_dashboard_guide", "validate_dashboard",
			"preview_panel", "list_metrics", "list_metric_labels", "list_label_values", "list_metric_series",
			"get_metric_cardinality");
	}

	@Test
	void listProjectsReturnsTheUsersProjectsWithOrgAndRole() throws Exception {
		UUID web = createProject("Web", "web");
		Account member = accounts.signUp();
		accounts.addOrgMember(orgId, member, "MEMBER");
		jdbcTemplate.update("INSERT INTO project_members (project_id, org_id, user_id, role) VALUES (?, ?, ?, 'EDITOR')", web,
			orgId, member.id());
		createProject("Hidden", "hidden");
		String token = createToken(member, "member", "[\"dashboards:read\"]", null);

		ToolResult result = mcp.call(token, "list_projects", Map.of());

		assertThat(result.isError()).isFalse();
		JsonNode projects = result.json();
		assertThat(projects).hasSize(1);
		assertThat(projects.get(0).get("id").asString()).isEqualTo(web.toString());
		assertThat(projects.get(0).get("name").asString()).isEqualTo("Web");
		assertThat(projects.get(0).get("orgName").asString()).isEqualTo("Acme");
		assertThat(projects.get(0).get("role").asString()).isEqualTo("EDITOR");
		assertThat(projects.get(0).get("internal").asBoolean()).isFalse();
		assertThat(projects.get(0).get("archived").asBoolean()).isFalse();
	}

	@Test
	void orgOwnerSeesEveryProjectAsAdmin() throws Exception {
		createProject("Web", "web");
		createProject("Api", "api");

		JsonNode projects = mcp.call(createToken("[\"dashboards:read\"]"), "list_projects", Map.of()).json();

		assertThat(projects).hasSize(2);
		assertThat(projects.get(0).get("name").asString()).isEqualTo("Api");
		assertThat(projects.get(0).get("role").asString()).isEqualTo("ADMIN");
	}

	@Test
	void projectRestrictionNarrowsTheList() throws Exception {
		UUID web = createProject("Web", "web");
		createProject("Api", "api");
		String token = createToken(owner, "limited", "[\"dashboards:read\"]", "[\"" + web + "\"]");

		JsonNode projects = mcp.call(token, "list_projects", Map.of()).json();

		assertThat(projects).hasSize(1);
		assertThat(projects.get(0).get("id").asString()).isEqualTo(web.toString());
	}

	@Test
	void adminSeesTheInternalProjectAsReadOnly() throws Exception {
		Account admin = accounts.signUpAdmin();
		String token = createToken(admin, "admin", "[\"dashboards:read\"]", null);

		List<String> internal = mcp.call(token, "list_projects", Map.of()).json().valueStream()
			.filter((project) -> project.get("internal").asBoolean())
			.map((project) -> project.get("role").asString()).toList();

		assertThat(internal).containsOnly("VIEWER");
	}
}

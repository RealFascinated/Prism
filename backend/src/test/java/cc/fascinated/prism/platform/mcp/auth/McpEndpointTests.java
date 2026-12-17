package cc.fascinated.prism.platform.mcp.auth;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

class McpEndpointTests extends IntegrationTestBase {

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

	private void assertUnauthorized(McpTestClient.Reply reply, String code) {
		Problems.assertProblem(reply, 401, code, "Bearer");
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {"prm_not-a-real-token", "not-prefixed"})
	void aMissingOrUnknownTokenIsRefusedWithBearer(String token) throws Exception {
		assertUnauthorized(mcp.rpc(token, "tools/list", Map.of()), token == null ? "missing_token" : "invalid_token");
	}

	@Test
	void sessionCookieIsNotAccepted() throws Exception {
		String cookie = "SESSION=" + owner.client().cookie("SESSION");
		assertThat(owner.client().cookie("SESSION")).isNotNull();

		assertUnauthorized(mcp.rpc(null, cookie, "tools/list", Map.of()), "missing_token");
	}

	@Test
	void listProjectsReturnsTheUsersProjectsWithTheirRole() throws Exception {
		UUID web = ProjectFixtures.createProject(owner, orgId, "Web", "web", null);
		Account member = accounts().signUp();
		accounts().addOrgMember(orgId, member, "MEMBER");
		ProjectFixtures.addProjectMember(jdbcTemplate, web, orgId, member, "EDITOR");
		ProjectFixtures.createProject(owner, orgId, "Hidden", "hidden", null);

		ToolResult memberResult = mcp.call(accounts().createAccessToken(member, "member", "[\"dashboards:read\"]", null),
			"list_projects", Map.of());
		assertThat(memberResult.isError()).isFalse();
		JsonNode memberProjects = memberResult.json();
		assertThat(memberProjects).hasSize(1);
		assertThat(memberProjects.get(0).get("id").asString()).isEqualTo(web.toString());
		assertThat(memberProjects.get(0).get("role").asString()).isEqualTo("EDITOR");

		JsonNode ownerProjects = mcp.call(accounts().createAccessToken(owner, "owner", "[\"dashboards:read\"]", null),
			"list_projects", Map.of()).json();
		assertThat(ownerProjects).hasSize(2);
		assertThat(ownerProjects.valueStream().map((project) -> project.get("role").asString()).toList())
			.containsOnly("ADMIN");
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
	void adminSeesTheInternalProjectAsReadOnly() throws Exception {
		Account admin = accounts().signUpAdmin();
		String token = accounts().createAccessToken(admin, "admin", "[\"dashboards:read\"]", null);

		List<String> internal = mcp.call(token, "list_projects", Map.of()).json().valueStream()
			.filter((project) -> project.get("internal").asBoolean())
			.map((project) -> project.get("role").asString()).toList();

		assertThat(internal).containsOnly("VIEWER");
	}
}

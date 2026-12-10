package cc.fascinated.prism.platform.mcp.tool;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.platform.mcp.guide.GuideTopic;
import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.McpTestClient;
import java.util.ArrayList;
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

/**
 * The guide and schema resources and the workflow prompts through the real {@code /api/mcp} endpoint.
 */
class McpResourcesAndPromptsTests extends IntegrationTestBase {

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;

	private McpTestClient mcp;
	private String token;

	@BeforeEach
	void seed() throws Exception {
		AccountFixtures accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		mcp = new McpTestClient(port);
		Account owner = accounts.signUp();
		Reply created = owner.client().post("/api/v1/user/access-tokens",
			"{\"name\":\"t-" + UUID.randomUUID() + "\",\"scopes\":[\"dashboards:read\"]}");
		assertThat(created.status()).isEqualTo(201);
		token = created.body().get("token").asString();
	}

	private JsonNode result(String method, Map<String, Object> params) throws Exception {
		JsonNode body = mcp.rpc(token, method, params).json();
		assertThat(body.has("error")).as(body.toString()).isFalse();
		return body.get("result");
	}

	private static List<String> values(JsonNode array, String field) {
		List<String> values = new ArrayList<>();
		array.forEach((element) -> values.add(element.get(field).asString()));
		return values;
	}

	@Test
	void theSchemaIsAResourceAndTheGuideIsAResourceTemplate() throws Exception {
		assertThat(values(result("resources/list", Map.of()).get("resources"), "uri"))
			.containsExactly("prism://schema/dashboard");
		assertThat(values(result("resources/templates/list", Map.of()).get("resourceTemplates"), "uriTemplate"))
			.containsExactly("prism://guide/{topic}");
	}

	@Test
	void readingTheSchemaReturnsTheLiveJsonSchema() throws Exception {
		JsonNode contents = result("resources/read", Map.of("uri", "prism://schema/dashboard")).get("contents").get(0);

		assertThat(contents.get("uri").asString()).isEqualTo("prism://schema/dashboard");
		assertThat(contents.get("text").asString()).isEqualTo(mcp.call(token, "get_dashboard_schema", Map.of()).text());
	}

	@Test
	void readingAGuideTopicReturnsTheSameTextAsTheTool() throws Exception {
		for (GuideTopic topic : GuideTopic.values()) {
			JsonNode contents = result("resources/read", Map.of("uri", "prism://guide/" + topic.id())).get("contents")
				.get(0);

			assertThat(contents.get("text").asString()).as(topic.id())
				.isEqualTo(mcp.call(token, "get_dashboard_guide", Map.of("topic", topic.id())).text());
		}
	}

	@Test
	void readingAnUnknownGuideTopicFails() throws Exception {
		JsonNode body = mcp.rpc(token, "resources/read", Map.of("uri", "prism://guide/nope")).json();

		assertThat(body.has("error")).as(body.toString()).isTrue();
		assertThat(body.toString()).contains("unknown_topic");
	}

	@Test
	void theWorkflowPromptsAreListed() throws Exception {
		JsonNode prompts = result("prompts/list", Map.of()).get("prompts");

		assertThat(values(prompts, "name")).containsExactlyInAnyOrder("build_dashboard", "review_dashboard", "instrument_service");
		for (JsonNode prompt : prompts) {
			assertThat(prompt.get("arguments").get(0).get("required").asBoolean()).isTrue();
		}
	}

	@Test
	void buildDashboardEncodesTheWorkflowAndCarriesTheGoal() throws Exception {
		JsonNode messages = result("prompts/get",
			Map.of("name", "build_dashboard", "arguments", Map.of("goal", "players online over time")))
			.get("messages");
		String text = messages.get(0).get("content").get("text").asString();

		assertThat(text).contains("players online over time", "list_event_names", "get_dashboard_guide",
			"preview_panel", "dryRun=true", "expectedVersion", "list_metrics", "Use only event names, metrics, property keys and labels");
	}

	@Test
	void reviewDashboardCarriesTheDashboard() throws Exception {
		JsonNode messages = result("prompts/get",
			Map.of("name", "review_dashboard", "arguments", Map.of("dashboard", "Shop"))).get("messages");
		String text = messages.get(0).get("content").get("text").asString();

		assertThat(text).contains("Shop", "validate_dashboard", "preview_panel", "includeDefinition=true");
	}

	@Test
	void resourcesAndPromptsNeedAToken() throws Exception {
		assertThat(mcp.rpc(null, "resources/list", Map.of()).status()).isEqualTo(401);
		assertThat(mcp.rpc(null, "prompts/list", Map.of()).status()).isEqualTo(401);
	}
}

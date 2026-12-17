package cc.fascinated.prism.platform.mcp.tool;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.platform.mcp.guide.GuideTopic;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.McpTestClient;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The guide and schema resources and the workflow prompts through the real {@code /api/mcp} endpoint.
 */
class McpResourcesAndPromptsTests extends IntegrationTestBase {

	private McpTestClient mcp;
	private String token;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		mcp = new McpTestClient(port);
		Account owner = accounts().signUp();
		token = accounts().createAccessToken(owner, "t-" + UUID.randomUUID(), "[\"dashboards:read\"]", null);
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
	void resourcesServeWhatTheToolsServe() throws Exception {
		JsonNode contents = result("resources/read", Map.of("uri", "prism://schema/dashboard")).get("contents").get(0);
		assertThat(contents.get("text").asString()).isEqualTo(mcp.call(token, "get_dashboard_schema", Map.of()).text());

		for (GuideTopic topic : GuideTopic.values()) {
			JsonNode guideContents = result("resources/read", Map.of("uri", "prism://guide/" + topic.id())).get("contents")
				.get(0);
			assertThat(guideContents.get("text").asString()).as(topic.id())
				.isEqualTo(mcp.call(token, "get_dashboard_guide", Map.of("topic", topic.id())).text());
		}
	}

	@Test
	void eachPromptIsListedAndReturnsMessagesContainingItsArgument() throws Exception {
		JsonNode prompts = result("prompts/list", Map.of()).get("prompts");
		assertThat(values(prompts, "name")).containsExactlyInAnyOrder("build_dashboard", "review_dashboard",
			"instrument_service");

		for (JsonNode prompt : prompts) {
			String name = prompt.get("name").asString();
			String argument = prompt.get("arguments").get(0).get("name").asString();
			JsonNode messages = result("prompts/get", Map.of("name", name, "arguments", Map.of(argument, "marker-" + name)))
				.get("messages");
			assertThat(messages.get(0).get("content").get("text").asString()).as(name).contains("marker-" + name);
		}
	}
}

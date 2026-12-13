package cc.fascinated.prism.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Talks to the real {@code /api/mcp} endpoint the way an MCP client does: JSON-RPC over HTTP POST, with an optional
 * bearer token and an optional raw cookie header.
 */
public final class McpTestClient {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	public record Reply(int status, String wwwAuthenticate, String contentType, String body) {

		/**
		 * The JSON-RPC message, which arrives as plain JSON or as a single server-sent event.
		 */
		public JsonNode json() {
			String content = body;
			for (String line : body.split("\n")) {
				if (line.startsWith("data:")) {
					content = line.substring("data:".length()).trim();
					break;
				}
			}
			return MAPPER.readTree(content);
		}
	}

	public record ToolResult(boolean isError, String text) {

		public JsonNode json() {
			return MAPPER.readTree(text);
		}
	}

	private final String url;
	private final HttpClient client = HttpClient.newHttpClient();

	public McpTestClient(int port) {
		this.url = "http://localhost:" + port + "/api/mcp";
	}

	/**
	 * Sends a JSON-RPC request.
	 *
	 * @param bearerToken the access token, or {@code null} for none
	 * @param cookieHeader a raw {@code Cookie} header, or {@code null} for none
	 */
	public Reply rpc(String bearerToken, String cookieHeader, String method, Map<String, Object> params)
		throws Exception {
		HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
			.header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
			.POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(
				Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params))));
		if (bearerToken != null) {
			builder.header("Authorization", "Bearer " + bearerToken);
		}
		if (cookieHeader != null) {
			builder.header("Cookie", cookieHeader);
		}
		HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
		return new Reply(response.statusCode(), response.headers().firstValue("WWW-Authenticate").orElse(null),
			response.headers().firstValue("Content-Type").orElse(""), response.body());
	}

	public Reply rpc(String bearerToken, String method, Map<String, Object> params) throws Exception {
		return rpc(bearerToken, null, method, params);
	}

	/**
	 * Names of the tools {@code tools/list} returns for a token.
	 */
	public java.util.List<String> listToolNames(String bearerToken) throws Exception {
		Reply reply = rpc(bearerToken, "tools/list", Map.of());
		java.util.List<String> names = new java.util.ArrayList<>();
		reply.json().get("result").get("tools").forEach((tool) -> names.add(tool.get("name").asString()));
		return names;
	}

	/**
	 * Calls a project-scoped tool with {@code project} set and the remaining arguments as name/value pairs.
	 *
	 * @param bearerToken the access token
	 * @param tool the tool name
	 * @param project the project the call is scoped to
	 * @param arguments argument-name and value pairs
	 * @return the tool result
	 */
	public ToolResult call(String bearerToken, String tool, UUID project, Object... arguments) throws Exception {
		Map<String, Object> map = new LinkedHashMap<>();
		map.put("project", project.toString());
		for (int index = 0; index < arguments.length; index += 2) {
			map.put((String) arguments[index], arguments[index + 1]);
		}
		return call(bearerToken, tool, map);
	}

	/**
	 * Asserts a tool call succeeded and returns its JSON.
	 *
	 * @param result the tool result
	 * @return the parsed JSON
	 */
	public static JsonNode ok(ToolResult result) {
		assertThat(result.isError()).as(result.text()).isFalse();
		return result.json();
	}

	/**
	 * Asserts a tool call failed with the given error code and returns its JSON.
	 *
	 * @param result the tool result
	 * @param code the expected error code
	 * @return the parsed JSON
	 */
	public static JsonNode failure(ToolResult result, String code) {
		assertThat(result.isError()).as(result.text()).isTrue();
		assertThat(result.json().get("code").asString()).as(result.text()).isEqualTo(code);
		return result.json();
	}

	/**
	 * Calls a tool and unwraps its first text content.
	 */
	public ToolResult call(String bearerToken, String tool, Map<String, Object> arguments) throws Exception {
		JsonNode body = rpc(bearerToken, "tools/call", Map.of("name", tool, "arguments", arguments)).json();
		if (body.has("error")) {
			return new ToolResult(true, body.get("error").toString());
		}
		JsonNode result = body.get("result");
		JsonNode content = result.get("content");
		String text = content != null && content.size() > 0 ? content.get(0).get("text").asString() : "";
		return new ToolResult(result.has("isError") && result.get("isError").asBoolean(), text);
	}
}

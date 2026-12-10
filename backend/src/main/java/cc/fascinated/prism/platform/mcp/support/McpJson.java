package cc.fascinated.prism.platform.mcp.support;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Serialises tool results with ISO dates and without null fields, which only spend a model's context. A tool that
 * returns the resulting string is passed to the client as text unchanged.
 */
public final class McpJson {

	private static final JsonMapper MAPPER = JsonMapper.builder().findAndAddModules()
		.disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
		.changeDefaultPropertyInclusion((inclusion) -> JsonInclude.Value.construct(JsonInclude.Include.NON_NULL,
			JsonInclude.Include.NON_NULL))
		.build();

	/**
	 * Serialises a tool result to the JSON text MCP returns.
	 *
	 * @param value the result
	 * @return the JSON text
	 */
	public static String write(Object value) {
		return MAPPER.writeValueAsString(value);
	}
}

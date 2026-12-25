package cc.fascinated.prism.support;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Shared JSON helpers for building request bodies and reading query responses in tests.
 */
public final class TestJson {

	public static final JsonMapper MAPPER = JsonMapper.builder().build();

	/**
	 * Serialises a value to a JSON string.
	 *
	 * @param value the value to write, usually a map or list of plain objects
	 * @return the JSON text
	 */
	public static String write(Object value) {
		return MAPPER.writeValueAsString(value);
	}

	/**
	 * Reads one string field from every element of a JSON array, in order.
	 *
	 * @param array the array of objects
	 * @param field the field to read from each object
	 * @return the field values
	 */
	public static List<String> texts(JsonNode array, String field) {
		List<String> texts = new ArrayList<>();
		for (JsonNode element : array) {
			texts.add(element.get(field).asString());
		}
		return texts;
	}

	/**
	 * Reads one series' bucket values, keeping a bucket with no value as {@code null}.
	 *
	 * @param series a series object from a query response
	 * @return one entry per bucket
	 */
	public static List<Double> values(JsonNode series) {
		List<Double> values = new ArrayList<>();
		for (JsonNode value : series.get("values")) {
			values.add(value.isNull() ? null : value.asDouble());
		}
		return values;
	}
}

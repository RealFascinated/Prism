package cc.fascinated.prism.common.json;

import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * RFC 7396 JSON merge patch.
 */
public final class JsonMergePatch {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	/**
	 * Applies a merge patch: objects merge key by key, a {@code null} removes the key, and any other value (arrays
	 * included) replaces what was there.
	 *
	 * @param target the document to patch; left untouched
	 * @param patch the patch
	 * @return the patched copy
	 */
	public static JsonNode apply(JsonNode target, JsonNode patch) {
		if (!patch.isObject()) {
			return patch.deepCopy();
		}
		ObjectNode result = target.isObject() ? ((ObjectNode) target).deepCopy() : MAPPER.createObjectNode();
		for (Map.Entry<String, JsonNode> entry : patch.properties()) {
			if (entry.getValue().isNull()) {
				result.remove(entry.getKey());
			} else {
				result.set(entry.getKey(), apply(result.path(entry.getKey()), entry.getValue()));
			}
		}
		return result;
	}
}

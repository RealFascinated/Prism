package cc.fascinated.prism.common.json;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class JsonMergePatchTests {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	private static JsonNode apply(String target, String patch) {
		return JsonMergePatch.apply(MAPPER.readTree(target), MAPPER.readTree(patch));
	}

	@Test
	void followsTheRfc7396Examples() {
		assertThat(apply("{\"a\":\"b\"}", "{\"a\":\"c\"}")).isEqualTo(MAPPER.readTree("{\"a\":\"c\"}"));
		assertThat(apply("{\"a\":\"b\"}", "{\"b\":\"c\"}")).isEqualTo(MAPPER.readTree("{\"a\":\"b\",\"b\":\"c\"}"));
		assertThat(apply("{\"a\":\"b\"}", "{\"a\":null}")).isEqualTo(MAPPER.readTree("{}"));
		assertThat(apply("{\"a\":\"b\",\"b\":\"c\"}", "{\"a\":null}")).isEqualTo(MAPPER.readTree("{\"b\":\"c\"}"));
		assertThat(apply("{\"a\":[\"b\"]}", "{\"a\":\"c\"}")).isEqualTo(MAPPER.readTree("{\"a\":\"c\"}"));
		assertThat(apply("{\"a\":\"c\"}", "{\"a\":[\"b\"]}")).isEqualTo(MAPPER.readTree("{\"a\":[\"b\"]}"));
		assertThat(apply("{\"a\":{\"b\":\"c\"}}", "{\"a\":{\"b\":\"d\",\"c\":null}}"))
			.isEqualTo(MAPPER.readTree("{\"a\":{\"b\":\"d\"}}"));
		assertThat(apply("{\"a\":[{\"b\":\"c\"}]}", "{\"a\":[1]}")).isEqualTo(MAPPER.readTree("{\"a\":[1]}"));
		assertThat(apply("[\"a\",\"b\"]", "[\"c\",\"d\"]")).isEqualTo(MAPPER.readTree("[\"c\",\"d\"]"));
		assertThat(apply("{\"a\":\"foo\"}", "null")).isEqualTo(MAPPER.readTree("null"));
		assertThat(apply("{}", "{\"a\":{\"bb\":{\"ccc\":null}}}")).isEqualTo(MAPPER.readTree("{\"a\":{\"bb\":{}}}"));
	}

	@Test
	void leavesTheTargetUntouched() {
		JsonNode target = MAPPER.readTree("{\"a\":{\"b\":1}}");

		JsonMergePatch.apply(target, MAPPER.readTree("{\"a\":{\"b\":2}}"));

		assertThat(target).isEqualTo(MAPPER.readTree("{\"a\":{\"b\":1}}"));
	}
}

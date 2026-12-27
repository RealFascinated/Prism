package cc.fascinated.prism.analytics.dashboard.migration.step;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class GenericKindMigrationTests {

	private final JsonMapper mapper = JsonMapper.builder().build();

	@Test
	void regressionGenericKindOnPanelsAndVariablesBecomesTheGenericPresetKind() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":20,"
			+ "\"variables\":[{\"name\":\"a\",\"property\":\"actor_id\",\"actor_kind\":\"generic\"},"
			+ "{\"name\":\"b\",\"property\":\"actor_id\",\"actor_kind\":\"player\"}],"
			+ "\"panels\":[{\"id\":\"p1\",\"query\":{\"event_name\":\"e\",\"actor_kind\":\"generic\"}},"
			+ "{\"id\":\"p2\",\"query\":{\"event_name\":\"e\",\"actor_kind\":\"player\"}},"
			+ "{\"id\":\"p3\",\"query\":{\"event_name\":\"e\"}},{\"id\":\"p4\",\"type\":\"row\"}]}");

		new GenericKindMigration().apply(document);

		assertThat(document.path("variables").get(0).path("actor_kind").asString()).isEqualTo("actor");
		assertThat(document.path("variables").get(1).path("actor_kind").asString()).isEqualTo("player");
		assertThat(document.path("panels").get(0).path("query").path("actor_kind").asString()).isEqualTo("actor");
		assertThat(document.path("panels").get(1).path("query").path("actor_kind").asString()).isEqualTo("player");
		assertThat(document.path("panels").get(2).path("query").has("actor_kind")).isFalse();
	}
}

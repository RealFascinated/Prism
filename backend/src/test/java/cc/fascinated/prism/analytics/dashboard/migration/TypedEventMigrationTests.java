package cc.fascinated.prism.analytics.dashboard.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class TypedEventMigrationTests {

	private final JsonMapper mapper = JsonMapper.builder().build();
	private final TypedEventMigration migration = new TypedEventMigration();

	private ObjectNode nineteen(String variables, String query) {
		return (ObjectNode) mapper.readTree("{\"schema_version\":19,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"variables\":[" + variables + "],"
			+ "\"panels\":[{\"id\":\"p1\",\"title\":\"P\",\"type\":\"table\",\"grid\":{\"x\":0,\"y\":0,\"w\":12,\"h\":8},"
			+ "\"query\":" + query + "}]}");
	}

	private ObjectNode queryOf(ObjectNode document) {
		return (ObjectNode) document.path("panels").get(0).path("query");
	}

	private String kindOf(ObjectNode query) {
		return query.path("actor_kind").asString(null);
	}

	static Stream<Arguments> queriesLeftAlone() {
		return Stream.of(
			Arguments.of("{\"name\":\"region\",\"property\":\"region\"}",
				"{\"event_name\":\"e\",\"aggregation\":\"count\",\"filters\":["
					+ "{\"property\":\"region\",\"op\":\"eq\",\"value\":\"${region}\"}]}"),
			Arguments.of("", "{\"event_name\":\"e\",\"aggregation\":\"unique\",\"property\":\"name\","
				+ "\"group_by\":[\"country\"],\"filters\":[{\"property\":\"name\",\"op\":\"eq\",\"value\":\"abc\"}]}"),
			Arguments.of("", "{\"source\":\"usage\",\"aggregation\":\"sum\",\"property\":\"events\"}"),
			Arguments.of("", "{\"source\":\"metrics\",\"metric\":\"m\",\"aggregation\":\"sum\",\"group_by\":[\"actor_id\"]}"));
	}

	@Test
	void everyActorIdFieldPathGetsTheGenericKind() {
		ObjectNode filter = nineteen("", "{\"event_name\":\"e\",\"aggregation\":\"count\","
			+ "\"filters\":[{\"property\":\"actor_id\",\"op\":\"eq\",\"value\":\"abc\"}]}");
		ObjectNode groupBy = nineteen("", "{\"event_name\":\"e\",\"aggregation\":\"count\",\"group_by\":[\"actor_id\"]}");
		ObjectNode property = nineteen("", "{\"event_name\":\"e\",\"aggregation\":\"unique\",\"property\":\"actor_id\"}");
		ObjectNode metric = nineteen("", "{\"event_name\":\"e\",\"aggregation\":\"count\",\"metrics\":[{\"key\":\"k\","
			+ "\"aggregation\":\"unique\",\"property\":\"actor_id\"}]}");
		ObjectNode inner = nineteen("", "{\"event_name\":\"e\",\"aggregation\":\"sum\","
			+ "\"inner\":{\"group_by\":[\"actor_id\"],\"aggregation\":\"count\"}}");
		ObjectNode cohort = nineteen("", "{\"event_name\":\"e\",\"aggregation\":\"count\","
			+ "\"cohort\":{\"event_name\":\"c\",\"filters\":[{\"property\":\"actor_id\",\"op\":\"neq\",\"value\":\"\"}]}}");

		for (ObjectNode document : new ObjectNode[] {filter, groupBy, property, metric, inner, cohort}) {
			migration.apply(document);
			assertThat(kindOf(queryOf(document))).isEqualTo("generic");
		}
	}

	@Test
	void actorIdVariablesAndTheQueriesThatUseThemGetTheGenericKind() {
		ObjectNode document = nineteen("{\"name\":\"player\",\"property\":\"actor_id\"},"
			+ "{\"name\":\"region\",\"property\":\"region\"}",
			"{\"event_name\":\"e\",\"aggregation\":\"count\",\"filters\":["
				+ "{\"property\":\"actor_id\",\"op\":\"eq\",\"value\":\"${player}\"}]}");

		migration.apply(document);

		assertThat(document.path("variables").get(0).path("actor_kind").asString()).isEqualTo("generic");
		assertThat(document.path("variables").get(1).has("actor_kind")).isFalse();
		assertThat(kindOf(queryOf(document))).isEqualTo("generic");
	}

	@ParameterizedTest
	@MethodSource("queriesLeftAlone")
	void queriesThatDoNotFilterOrGroupByActorIdAreLeftAlone(String variables, String query) {
		ObjectNode document = nineteen(variables, query);

		migration.apply(document);

		assertThat(queryOf(document).has("actor_kind")).isFalse();
	}
}

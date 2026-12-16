package cc.fascinated.prism.analytics.dashboard.migration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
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

	@Test
	void actorIdFilterGetsTheGenericKind() {
		ObjectNode document = nineteen("", "{\"event_name\":\"e\",\"aggregation\":\"count\","
			+ "\"filters\":[{\"property\":\"actor_id\",\"op\":\"eq\",\"value\":\"abc\"}]}");

		migration.apply(document);

		assertThat(kindOf(queryOf(document))).isEqualTo("generic");
	}

	@Test
	void everyActorIdFieldPathGetsTheGenericKind() {
		ObjectNode groupBy = nineteen("", "{\"event_name\":\"e\",\"aggregation\":\"count\",\"group_by\":[\"actor_id\"]}");
		ObjectNode property = nineteen("", "{\"event_name\":\"e\",\"aggregation\":\"unique\",\"property\":\"actor_id\"}");
		ObjectNode metric = nineteen("", "{\"event_name\":\"e\",\"aggregation\":\"count\",\"metrics\":[{\"key\":\"k\","
			+ "\"aggregation\":\"unique\",\"property\":\"actor_id\"}]}");
		ObjectNode inner = nineteen("", "{\"event_name\":\"e\",\"aggregation\":\"sum\","
			+ "\"inner\":{\"group_by\":[\"actor_id\"],\"aggregation\":\"count\"}}");
		ObjectNode cohort = nineteen("", "{\"event_name\":\"e\",\"aggregation\":\"count\","
			+ "\"cohort\":{\"event_name\":\"c\",\"filters\":[{\"property\":\"actor_id\",\"op\":\"neq\",\"value\":\"\"}]}}");

		for (ObjectNode document : new ObjectNode[] {groupBy, property, metric, inner, cohort}) {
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

	@Test
	void aQueryFilteredByAnotherVariableIsLeftAlone() {
		ObjectNode document = nineteen("{\"name\":\"region\",\"property\":\"region\"}",
			"{\"event_name\":\"e\",\"aggregation\":\"count\",\"filters\":["
				+ "{\"property\":\"region\",\"op\":\"eq\",\"value\":\"${region}\"}]}");

		migration.apply(document);

		assertThat(queryOf(document).has("actor_kind")).isFalse();
	}

	@Test
	void stringsThatOnlyEqualAnActorIdAreLeftAlone() {
		ObjectNode document = nineteen("", "{\"event_name\":\"e\",\"aggregation\":\"unique\",\"property\":\"name\","
			+ "\"group_by\":[\"country\"],\"filters\":[{\"property\":\"name\",\"op\":\"eq\",\"value\":\"abc\"}]}");

		migration.apply(document);

		assertThat(queryOf(document).has("actor_kind")).isFalse();
	}

	@Test
	void usageAndMetricsQueriesAreLeftAlone() {
		ObjectNode usage = nineteen("", "{\"source\":\"usage\",\"aggregation\":\"sum\",\"property\":\"events\"}");
		ObjectNode metrics = nineteen("", "{\"source\":\"metrics\",\"metric\":\"m\",\"aggregation\":\"sum\","
			+ "\"group_by\":[\"actor_id\"]}");

		migration.apply(usage);
		migration.apply(metrics);

		assertThat(queryOf(usage).has("actor_kind")).isFalse();
		assertThat(queryOf(metrics).has("actor_kind")).isFalse();
	}

	@Test
	void theStepUpgradesFromVersionNineteen() {
		assertThat(migration.fromVersion()).isEqualTo(19);
	}
}

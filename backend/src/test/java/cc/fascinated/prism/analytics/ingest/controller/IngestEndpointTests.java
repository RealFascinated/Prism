package cc.fascinated.prism.analytics.ingest.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.ingest.dto.IngestRequest;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.support.IngestClient;
import cc.fascinated.prism.support.IngestClient.Response;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.ProjectFixtures.Seeded;
import com.clickhouse.client.api.Client;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class IngestEndpointTests extends IntegrationTestBase {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	@Autowired
	private Client clickHouse;
	@Autowired
	private MeterRegistry registry;
	@Autowired
	private PackRegistry packRegistry;
	@Autowired
	private JsonMapper jsonMapper;

	private IngestClient ingest() {
		return new IngestClient(port);
	}

	private static String batch(UUID batchId, Instant sentAt, String... events) {
		return "{\"batch_id\":\"" + batchId + "\",\"sent_at\":\"" + sentAt + "\",\"events\":["
			+ String.join(",", events) + "]}";
	}

	private static String batch(String... events) {
		return batch(UUID.randomUUID(), Instant.now(), events);
	}

	private long count(String sql) {
		return clickHouse.queryAll(sql).get(0).getLong(1);
	}

	/**
	 * Enables an actor kind for a project from one of its pack's presets, the way the settings API does, so ingest can
	 * resolve it.
	 *
	 * @param projectId the project to enable the kind in
	 * @param packType  the project's type, which owns the preset
	 * @param presetId  the preset to copy
	 * @throws Exception when the rules cannot be serialised
	 */
	private void enableKind(UUID projectId, String packType, String presetId) throws Exception {
		var rules = packRegistry.require(packType).presets().get(presetId);
		jdbcTemplate.update("INSERT INTO actor_kinds (project_id, kind, rules) VALUES (?, ?, CAST(? AS jsonb))",
			projectId, rules.kind(), jsonMapper.writeValueAsString(rules));
	}

	private long eventCount(Seeded seeded) {
		return count("SELECT count() FROM events WHERE project_id = '" + seeded.projectId() + "'");
	}

	@Test
	void documentedRequestModelIsAcceptedByTheParser() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		enableKind(seeded.projectId(), "generic", "generic");
		IngestRequest documented = new IngestRequest(UUID.randomUUID().toString(), Instant.now().toString(), null,
			List.of(new IngestRequest.IngestEvent("documented", Instant.now().toString(), 1.5, "actor",
				"actor-1", Map.of("plan", "pro"), null)), null);

		Response response = ingest().post(seeded.key(), MAPPER.writeValueAsString(documented));

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body().get("accepted").asInt()).isEqualTo(1);
		assertThat(response.body().get("rejected").size()).isZero();
		assertThat(eventCount(seeded)).isEqualTo(1);
	}

	@Test
	void happyPathStoresRowsAndRollup() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate, 30, false);
		enableKind(seeded.projectId(), "generic", "generic");
		Response response = ingest().post(seeded.key(), batch(
			"{\"event_name\":\"purchase\",\"value\":9.5,\"actor_kind\":\"actor\",\"actor_id\":\"u1\","
				+ "\"properties\":{\"plan\":\"pro\",\"seats\":3,\"beta\":true}}",
			"{\"event_name\":\"login\"}"));

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body().get("accepted").asInt()).isEqualTo(2);
		assertThat(response.body().get("rejected").isArray()).isTrue();
		assertThat(response.body().get("rejected").size()).isZero();

		String where = "project_id = '" + seeded.projectId() + "'";
		assertThat(eventCount(seeded)).isEqualTo(2);
		var purchase = clickHouse.queryAll("SELECT value, actor_id, retention_days, "
			+ "toString(properties.plan) AS plan, toString(properties.seats) AS seats, "
			+ "toString(properties.beta) AS beta, received_at >= now() - 60 AS recent FROM events WHERE " + where
			+ " AND event_name = 'purchase'").get(0);
		assertThat(purchase.getDouble("value")).isEqualTo(9.5);
		assertThat(purchase.getString("actor_id")).isEqualTo("u1");
		assertThat(purchase.getInteger("retention_days")).isEqualTo(30);
		assertThat(purchase.getString("plan")).isEqualTo("pro");
		assertThat(purchase.getString("seats")).isEqualTo("3");
		assertThat(purchase.getString("beta")).isEqualTo("true");
		assertThat(purchase.getInteger("recent")).isEqualTo(1);
		assertThat(count("SELECT sum(event_count) FROM events_hourly WHERE " + where)).isEqualTo(2);
	}

	@Test
	void rejectsInvalidEventsAndStoresTheRest() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		String longKey = "k".repeat(129);
		StringBuilder manyProperties = new StringBuilder("{");
		for (int i = 0; i < 65; i++) {
			manyProperties.append(i > 0 ? "," : "").append("\"p").append(i).append("\":1");
		}
		manyProperties.append('}');
		Response response = ingest().post(seeded.key(), batch(
			"{\"event_name\":\"ok\"}",
			"{\"event_name\":\"\"}",
			"{\"event_name\":\"a\",\"timestamp\":\"yesterday\"}",
			"{\"event_name\":\"a\",\"timestamp\":\"" + Instant.now().minus(8, ChronoUnit.DAYS) + "\"}",
			"{\"event_name\":\"a\",\"timestamp\":\"" + Instant.now().plus(2, ChronoUnit.HOURS) + "\"}",
			"{\"event_name\":\"a\",\"value\":\"12\"}",
			"{\"event_name\":\"a\",\"properties\":{\"a.b\":1}}",
			"{\"event_name\":\"a\",\"properties\":{\"" + longKey + "\":1}}",
			"{\"event_name\":\"a\",\"properties\":{\"nested\":{\"x\":1}}}",
			"{\"event_name\":\"a\",\"properties\":{\"list\":[1]}}",
			"{\"event_name\":\"a\",\"properties\":{\"nothing\":null}}",
			"{\"event_name\":\"a\",\"properties\":{\"big\":\"" + "x".repeat(1025) + "\"}}",
			"{\"event_name\":\"a\",\"properties\":" + manyProperties + "}"));

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body().get("accepted").asInt()).isEqualTo(1);
		String[] expected = {"", "invalid_event_name", "invalid_timestamp", "timestamp_out_of_window",
			"timestamp_out_of_window", "invalid_value", "invalid_property_key", "invalid_property_key",
			"invalid_property_value", "invalid_property_value", "invalid_property_value", "invalid_property_value",
			"too_many_properties"};
		JsonNode rejected = response.body().get("rejected");
		assertThat(rejected.size()).isEqualTo(12);
		for (int i = 0; i < rejected.size(); i++) {
			assertThat(rejected.get(i).get("index").asInt()).isEqualTo(i + 1);
			assertThat(rejected.get(i).get("code").asString()).isEqualTo(expected[i + 1]);
			assertThat(rejected.get(i).get("message").asString()).isNotBlank();
		}
		assertThat(eventCount(seeded)).isEqualTo(1);
	}

	@Test
	void rejectsBadKeys() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		String body = batch("{\"event_name\":\"a\"}");
		String revoked = ProjectFixtures.apiKey(jdbcTemplate, seeded.projectId(), null, "SECRET", true, new String[0]).key();

		for (String key : new String[] {"nope", revoked}) {
			Response response = ingest().post(key, body);
			assertThat(response.status()).isEqualTo(401);
			assertThat(response.contentType()).startsWith("application/problem+json");
			assertThat(response.body().get("code").asString()).isEqualTo("invalid_key");
		}
		assertThat(ingest().post(null, body).status()).isEqualTo(401);
		// A SECRET key may not travel in the body.
		assertThat(ingest().post(null, body.replaceFirst("\\{", "{\"api_key\":\"" + seeded.key() + "\",")).status())
			.isEqualTo(401);
		assertThat(eventCount(seeded)).isZero();
	}

	@Test
	void turnsAwayUnauthenticatedCallersBeforeReadingTheBody() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		byte[] oversize = new byte[2_000_000];
		java.util.Arrays.fill(oversize, (byte) 'x');

		assertThat(ingest().send("POST", "nope", oversize).status()).isEqualTo(401);
		assertThat(ingest().send("POST", "prism_" + UUID.randomUUID(), oversize).status()).isEqualTo(401);
		assertThat(ingest().send("POST", null, oversize, "Content-Encoding", "gzip").status()).isEqualTo(401);
		assertThat(ingest().send("POST", seeded.key(), oversize).status()).isEqualTo(413);
	}

	@Test
	void archivedProjectIsForbidden() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate, 30, true);
		Response response = ingest().post(seeded.key(), batch("{\"event_name\":\"a\"}"));
		assertThat(response.status()).isEqualTo(403);
		assertThat(response.contentType()).startsWith("application/problem+json");
		assertThat(response.body().get("code").asString()).isEqualTo("project_archived");
		assertThat(eventCount(seeded)).isZero();
	}

	@Test
	void rejectsOversizeAndMalformedBatches() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		String padding = "x".repeat(1_048_576);
		Response tooLarge = ingest().post(seeded.key(), batch("{\"event_name\":\"a\",\"properties\":{\"p\":\"" + padding + "\"}}"));
		assertThat(tooLarge.status()).isEqualTo(413);
		assertThat(tooLarge.body().get("code").asString()).isEqualTo("batch_too_large");

		// A gzip body is limited after decompression.
		ByteArrayOutputStream zipped = new ByteArrayOutputStream();
		try (GZIPOutputStream gzip = new GZIPOutputStream(zipped)) {
			gzip.write(batch("{\"event_name\":\"a\",\"properties\":{\"p\":\"" + padding + "\"}}")
				.getBytes(StandardCharsets.UTF_8));
		}
		assertThat(ingest().send("POST", seeded.key(), zipped.toByteArray(), "Content-Encoding", "gzip").status())
			.isEqualTo(413);

		String[] invalid = {
			"not json",
			"{\"batch_id\":\"" + UUID.randomUUID() + "\",\"sent_at\":\"" + Instant.now() + "\",\"events\":[]}",
			"{\"batch_id\":\"nope\",\"sent_at\":\"" + Instant.now() + "\",\"events\":[{\"event_name\":\"a\"}]}",
			"{\"batch_id\":\"" + UUID.randomUUID() + "\",\"sent_at\":\"soon\",\"events\":[{\"event_name\":\"a\"}]}",
			batch(java.util.Collections.nCopies(501, "{\"event_name\":\"a\"}").toArray(String[]::new))};
		for (String body : invalid) {
			Response response = ingest().post(seeded.key(), body);
			assertThat(response.status()).as(body.substring(0, Math.min(60, body.length()))).isEqualTo(400);
			assertThat(response.body().get("code").asString()).isEqualTo("invalid_batch");
		}
		assertThat(eventCount(seeded)).isZero();
	}

	@Test
	void countsWholeBatchRejectsByCode() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		Counter invalidBatches = registry.counter("prism.ingest.batches.rejected", "code", "invalid_batch");
		Counter rejectedBytes = registry.counter("prism.ingest.bytes");
		double before = invalidBatches.count();
		double bytesBefore = rejectedBytes.count();

		ingest().post(seeded.key(), "not json");
		ingest().post(seeded.key(), batch());

		assertThat(invalidBatches.count() - before).isEqualTo(2.0);
		assertThat(rejectedBytes.count() - bytesBefore).as("their bytes are counted too").isPositive();
	}

	@Test
	void countsRejectedMetricPointsByCode() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		double before = registry.find("prism.ingest.metrics.rejected").counters().stream()
			.mapToDouble(Counter::count).sum();
		String body = "{\"batch_id\":\"" + UUID.randomUUID() + "\",\"sent_at\":\"" + Instant.now()
			+ "\",\"metrics\":[{\"name\":\"Not A Valid Name\",\"kind\":\"gauge\",\"value\":1}]}";

		Response response = ingest().post(seeded.key(), body);

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body().get("rejected_metrics")).isNotEmpty();
		assertThat(registry.find("prism.ingest.metrics.rejected").counters().stream().mapToDouble(Counter::count).sum()
			- before).isEqualTo(1.0);
	}

	@Test
	void acceptsGzipBody() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		ByteArrayOutputStream zipped = new ByteArrayOutputStream();
		try (GZIPOutputStream gzip = new GZIPOutputStream(zipped)) {
			gzip.write(batch("{\"event_name\":\"a\"}").getBytes(StandardCharsets.UTF_8));
		}
		Response response = ingest().send("POST", seeded.key(), zipped.toByteArray(), "Content-Encoding", "gzip");
		assertThat(response.status()).isEqualTo(200);
		assertThat(eventCount(seeded)).isEqualTo(1);
	}

	@Test
	void reportsCorruptGzipAsInvalidBatchOnlyAfterTheKeyIsChecked() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		byte[] notGzip = "this is not gzip".getBytes(StandardCharsets.UTF_8);
		Response response = ingest().send("POST", seeded.key(), notGzip, "Content-Encoding", "gzip");
		assertThat(response.status()).isEqualTo(400);
		assertThat(response.body().get("code").asString()).isEqualTo("invalid_batch");
		assertThat(response.body().get("detail").asString()).contains("gzip");

		ByteArrayOutputStream zipped = new ByteArrayOutputStream();
		try (GZIPOutputStream gzip = new GZIPOutputStream(zipped)) {
			gzip.write(batch("{\"event_name\":\"a\"}").getBytes(StandardCharsets.UTF_8));
		}
		byte[] whole = zipped.toByteArray();
		byte[] truncated = java.util.Arrays.copyOf(whole, whole.length - 10);
		Response cutOff = ingest().send("POST", seeded.key(), truncated, "Content-Encoding", "gzip");
		assertThat(cutOff.status()).isEqualTo(400);
		assertThat(cutOff.body().get("code").asString()).isEqualTo("invalid_batch");

		Response unauthenticated = ingest().send("POST", null, notGzip, "Content-Encoding", "gzip");
		assertThat(unauthenticated.status()).isEqualTo(401);
		assertThat(eventCount(seeded)).isZero();
	}

	@Test
	void rejectsNonObjectEventsAndBadActorIdsWithTheirOwnCodes() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		Response response = ingest().post(seeded.key(), batch("42", "{\"event_name\":\"a\",\"actor_id\":\"" + "x".repeat(1025)
			+ "\"}", "{\"event_name\":\"a\",\"actor_id\":7}"));
		assertThat(response.status()).isEqualTo(200);
		JsonNode rejected = response.body().get("rejected");
		assertThat(rejected.get(0).get("code").asString()).isEqualTo("invalid_event");
		assertThat(rejected.get(1).get("code").asString()).isEqualTo("invalid_actor_id");
		assertThat(rejected.get(2).get("code").asString()).isEqualTo("invalid_actor_id");
	}

	@Test
	void replayedBatchIdInsertsOnlyOnce() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		String body = batch(UUID.randomUUID(), Instant.now(), "{\"event_name\":\"a\"}", "{\"event_name\":\"\"}");

		Response first = ingest().post(seeded.key(), body);
		Response replay = ingest().post(seeded.key(), body);

		assertThat(first.status()).isEqualTo(200);
		assertThat(replay.status()).isEqualTo(200);
		assertThat(replay.body()).isEqualTo(first.body());
		assertThat(first.body().get("accepted").asInt()).isEqualTo(1);
		assertThat(eventCount(seeded)).isEqualTo(1);
		assertThat(count("SELECT sum(event_count) FROM events_hourly WHERE project_id = '" + seeded.projectId() + "'"))
			.isEqualTo(1);
	}

	@Test
	void correctsClientClockSkew() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		// The client clock is 10 days behind: its timestamps are far outside the window until corrected.
		Instant clientNow = Instant.now().minus(10, ChronoUnit.DAYS);
		Response response = ingest().post(seeded.key(), batch(UUID.randomUUID(), clientNow,
			"{\"event_name\":\"skewed\",\"timestamp\":\"" + clientNow.minusSeconds(60) + "\"}",
			"{\"event_name\":\"too_old\",\"timestamp\":\"" + clientNow.minus(8, ChronoUnit.DAYS) + "\"}"));

		assertThat(response.body().get("accepted").asInt()).isEqualTo(1);
		assertThat(response.body().get("rejected").get(0).get("code").asString()).isEqualTo("timestamp_out_of_window");
		long driftSeconds = count("SELECT abs(dateDiff('second', timestamp, now64(3) - 60)) FROM events "
			+ "WHERE project_id = '" + seeded.projectId() + "' AND event_name = 'skewed'");
		assertThat(driftSeconds).isLessThan(10);
	}

	@Test
	void publicKeysMayUseBodyKeyAndAreOriginChecked() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		String publicKey = ProjectFixtures.apiKey(jdbcTemplate, seeded.projectId(), null, "PUBLIC", false,
			new String[] {"https://app.example.com"}).key();
		String body = batch("{\"event_name\":\"page\"}").replaceFirst("\\{", "{\"api_key\":\"" + publicKey + "\",");

		Response ok = ingest().post(null, body, "Origin", "https://app.example.com");
		assertThat(ok.status()).isEqualTo(200);
		assertThat(ok.body().get("accepted").asInt()).isEqualTo(1);
		assertThat(ingest().post(null, body, "Origin", "https://evil.example.com").status()).isEqualTo(401);
		assertThat(ingest().post(null, body).status()).isEqualTo(401);
		assertThat(ingest().post(publicKey, batch("{\"event_name\":\"page\"}")).status()).isEqualTo(401);

		Response preflight = ingest().preflight("https://app.example.com");
		assertThat(preflight.status()).isEqualTo(200);
		assertThat(preflight.header("Access-Control-Allow-Origin")).contains("https://app.example.com");

		Response deniedPreflight = ingest().preflight("https://evil.example.com");
		assertThat(deniedPreflight.header("Access-Control-Allow-Origin")).isEmpty();
	}

	@Test
	void recordsLastUsedAtOnce() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		ingest().post(seeded.key(), batch("{\"event_name\":\"a\"}"));
		java.sql.Timestamp first = jdbcTemplate.queryForObject(
			"SELECT last_used_at FROM api_keys WHERE project_id = ?", java.sql.Timestamp.class, seeded.projectId());
		assertThat(first).isNotNull();
		ingest().post(seeded.key(), batch("{\"event_name\":\"a\"}"));
		java.sql.Timestamp second = jdbcTemplate.queryForObject(
			"SELECT last_used_at FROM api_keys WHERE project_id = ?", java.sql.Timestamp.class, seeded.projectId());
		assertThat(second).isEqualTo(first);
	}

	@Test
	void storesEachActorPairUnderItsKindAndProject() throws Exception {
		Seeded first = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		Seeded second = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		enableKind(first.projectId(), "generic", "generic");
		enableKind(first.projectId(), "generic", "web");
		enableKind(second.projectId(), "generic", "generic");

		Response response = ingest().post(first.key(), batch(
			"{\"event_name\":\"purchase\",\"actor_kind\":\"actor\",\"actor_id\":\"Same\"}",
			"{\"event_name\":\"purchase\",\"actor_kind\":\"visitor\",\"actor_id\":\"Same\","
				+ "\"properties\":{\"visitor_id\":\"Same\"}}"));
		assertThat(response.body().get("accepted").asInt()).isEqualTo(2);
		assertThat(ingest().post(second.key(), batch(
			"{\"event_name\":\"purchase\",\"actor_kind\":\"actor\",\"actor_id\":\"Same\"}"))
			.body().get("accepted").asInt()).isEqualTo(1);

		var rows = clickHouse.queryAll("SELECT actor_kind, actor_id FROM events WHERE project_id = '"
			+ first.projectId() + "' ORDER BY actor_kind");
		assertThat(rows).hasSize(2);
		assertThat(rows.get(0).getString("actor_kind")).isEqualTo("actor");
		assertThat(rows.get(0).getString("actor_id")).isEqualTo("Same");
		assertThat(rows.get(1).getString("actor_kind")).isEqualTo("visitor");
		assertThat(rows.get(1).getString("actor_id")).isEqualTo("Same");
		assertThat(count("SELECT count() FROM events WHERE project_id = '" + second.projectId()
			+ "' AND actor_kind = 'actor' AND actor_id = 'Same'")).isEqualTo(1);
	}

	@Test
	void storesUnattributedEventsAsGenericWithoutAnActorId() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		Response response = ingest().post(seeded.key(), batch("{\"event_name\":\"login\"}"));
		assertThat(response.body().get("accepted").asInt()).isEqualTo(1);
		var rows = clickHouse.queryAll("SELECT actor_kind, actor_id FROM events WHERE project_id = '"
			+ seeded.projectId() + "'");
		assertThat(rows.get(0).getString("actor_kind")).isEqualTo("generic");
		assertThat(rows.get(0).getString("actor_id")).isEmpty();
	}

	@Test
	void rejectsEachMalformedOrUnknownActorPairOnlyForItsEvent() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		enableKind(seeded.projectId(), "generic", "generic");
		Response response = ingest().post(seeded.key(), batch(
			"{\"event_name\":\"a\",\"actor_kind\":\"actor\"}",
			"{\"event_name\":\"a\",\"actor_id\":\"x\"}",
			"{\"event_name\":\"a\",\"actor_kind\":null,\"actor_id\":\"x\"}",
			"{\"event_name\":\"a\",\"actor_kind\":\"actor\",\"actor_id\":null}",
			"{\"event_name\":\"a\",\"actor_kind\":\"Actor\",\"actor_id\":\"x\"}",
			"{\"event_name\":\"a\",\"actor_kind\":\"ghost\",\"actor_id\":\"x\"}",
			"{\"event_name\":\"a\",\"actor_kind\":\"actor\",\"actor_id\":\"\"}",
			"{\"event_name\":\"a\",\"actor_kind\":\"actor\",\"actor_id\":\"" + "x".repeat(1025) + "\"}",
			"{\"event_name\":\"a\",\"project_id\":\"" + UUID.randomUUID() + "\",\"actor_kind\":\"actor\","
				+ "\"actor_id\":\"x\"}",
			"{\"event_name\":\"ok\",\"actor_kind\":\"actor\",\"actor_id\":\"" + "x".repeat(1024) + "\"}"));

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body().get("accepted").asInt()).isEqualTo(1);
		String[] expected = {"invalid_actor_id", "invalid_actor_kind", "invalid_actor_kind", "invalid_actor_id",
			"invalid_actor_kind", "unknown_actor_kind", "invalid_actor_id", "invalid_actor_id", "invalid_event"};
		JsonNode rejected = response.body().get("rejected");
		assertThat(rejected.size()).isEqualTo(expected.length);
		for (int i = 0; i < expected.length; i++) {
			assertThat(rejected.get(i).get("index").asInt()).isEqualTo(i);
			assertThat(rejected.get(i).get("code").asString()).isEqualTo(expected[i]);
		}
		assertThat(eventCount(seeded)).isEqualTo(1);
	}

	@Test
	void enforcesTheKeyKindsOfAnActorKindForPublicKeys() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		jdbcTemplate.update("UPDATE projects SET type = 'minecraft' WHERE id = ?", seeded.projectId());
		enableKind(seeded.projectId(), "minecraft", "minecraft");
		String publicKey = ProjectFixtures.apiKey(jdbcTemplate, seeded.projectId(), null, "PUBLIC", false,
			new String[] {"https://app.example.com"}).key();
		String player = "{\"event_name\":\"player.heartbeat\",\"actor_kind\":\"player\",\"actor_id\":\"p1\"}";

		Response response = ingest().post(publicKey, batch(player), "Origin", "https://app.example.com");

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body().get("rejected").get(0).get("code").asString()).isEqualTo("actor_kind_forbidden");
		assertThat(eventCount(seeded)).isZero();
	}
}

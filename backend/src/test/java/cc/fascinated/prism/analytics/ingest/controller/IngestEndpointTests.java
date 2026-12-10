package cc.fascinated.prism.analytics.ingest.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.analytics.ingest.dto.IngestRequest;
import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class IngestEndpointTests extends IntegrationTestBase {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private Client clickHouse;

	private record Response(int status, String contentType, JsonNode body) {
	}

	private record Seeded(UUID projectId, String key) {
	}

	private Seeded seedProject(int retentionDays, boolean archived) {
		UUID orgId = UUID.randomUUID();
		UUID projectId = UUID.randomUUID();
		jdbcTemplate.update("INSERT INTO orgs (id, slug, name) VALUES (?, ?, 'Org')", orgId, "org-" + orgId);
		jdbcTemplate.update("INSERT INTO projects (id, org_id, slug, name, retention_days, archived_at) "
			+ "VALUES (?, ?, 'p', 'P', ?, ?)", projectId, orgId, retentionDays,
			archived ? java.sql.Timestamp.from(Instant.now()) : null);
		return new Seeded(projectId, addKey(projectId, "SECRET", false, new String[0]));
	}

	private Seeded seedProject() {
		return seedProject(30, false);
	}

	private String addKey(UUID projectId, String kind, boolean revoked, String[] origins) {
		String key = "prism_" + UUID.randomUUID();
		jdbcTemplate.update("INSERT INTO api_keys (project_id, name, kind, key_prefix, key_hash, allowed_origins, "
				+ "revoked_at) VALUES (?, 'k', ?, 'prism_', ?, ?, ?)", projectId, kind, HashUtils.sha256(key), origins,
			revoked ? java.sql.Timestamp.from(Instant.now()) : null);
		return key;
	}

	private Response post(String key, String body, String... extraHeaders) throws Exception {
		return send("POST", key, body.getBytes(StandardCharsets.UTF_8), extraHeaders);
	}

	private Response send(String method, String key, byte[] body, String... extraHeaders) throws Exception {
		HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/ingest"))
			.method(method, HttpRequest.BodyPublishers.ofByteArray(body)).header("Content-Type", "application/json");
		if (key != null) {
			builder.header("Authorization", "Bearer " + key);
		}
		for (int i = 0; i < extraHeaders.length; i += 2) {
			builder.header(extraHeaders[i], extraHeaders[i + 1]);
		}
		HttpResponse<String> response = HttpClient.newHttpClient().send(builder.build(),
			HttpResponse.BodyHandlers.ofString());
		String text = response.body();
		return new Response(response.statusCode(), response.headers().firstValue("Content-Type").orElse(""),
			text.isBlank() ? null : MAPPER.readTree(text));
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

	private long eventCount(Seeded seeded) {
		return count("SELECT count() FROM events WHERE project_id = '" + seeded.projectId() + "'");
	}

	@Test
	void documentedRequestModelIsAcceptedByTheParser() throws Exception {
		Seeded seeded = seedProject();
		IngestRequest documented = new IngestRequest(UUID.randomUUID().toString(), Instant.now().toString(), null,
			List.of(new IngestRequest.IngestEvent("documented", Instant.now().toString(), 1.5, "actor-1",
				Map.of("plan", "pro"))), null);

		Response response = post(seeded.key(), MAPPER.writeValueAsString(documented));

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body().get("accepted").asInt()).isEqualTo(1);
		assertThat(response.body().get("rejected").size()).isZero();
		assertThat(eventCount(seeded)).isEqualTo(1);
	}

	@Test
	void happyPathStoresRowsAndRollup() throws Exception {
		Seeded seeded = seedProject(30, false);
		Response response = post(seeded.key(), batch(
			"{\"event_name\":\"purchase\",\"value\":9.5,\"actor_id\":\"u1\","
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
		Seeded seeded = seedProject();
		String longKey = "k".repeat(129);
		StringBuilder manyProperties = new StringBuilder("{");
		for (int i = 0; i < 65; i++) {
			manyProperties.append(i > 0 ? "," : "").append("\"p").append(i).append("\":1");
		}
		manyProperties.append('}');
		Response response = post(seeded.key(), batch(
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
		Seeded seeded = seedProject();
		String body = batch("{\"event_name\":\"a\"}");
		String revoked = addKey(seeded.projectId(), "SECRET", true, new String[0]);

		for (String key : new String[] {"nope", revoked}) {
			Response response = post(key, body);
			assertThat(response.status()).isEqualTo(401);
			assertThat(response.contentType()).startsWith("application/problem+json");
			assertThat(response.body().get("code").asString()).isEqualTo("invalid_key");
		}
		assertThat(post(null, body).status()).isEqualTo(401);
		// A SECRET key may not travel in the body.
		assertThat(post(null, body.replaceFirst("\\{", "{\"api_key\":\"" + seeded.key() + "\",")).status())
			.isEqualTo(401);
		assertThat(eventCount(seeded)).isZero();
	}

	@Test
	void turnsAwayUnauthenticatedCallersBeforeReadingTheBody() throws Exception {
		Seeded seeded = seedProject();
		byte[] oversize = new byte[2_000_000];
		java.util.Arrays.fill(oversize, (byte) 'x');

		assertThat(send("POST", "nope", oversize).status()).isEqualTo(401);
		assertThat(send("POST", "prism_" + UUID.randomUUID(), oversize).status()).isEqualTo(401);
		assertThat(send("POST", null, oversize, "Content-Encoding", "gzip").status()).isEqualTo(401);
		assertThat(send("POST", seeded.key(), oversize).status()).isEqualTo(413);
	}

	@Test
	void archivedProjectIsForbidden() throws Exception {
		Seeded seeded = seedProject(30, true);
		Response response = post(seeded.key(), batch("{\"event_name\":\"a\"}"));
		assertThat(response.status()).isEqualTo(403);
		assertThat(response.contentType()).startsWith("application/problem+json");
		assertThat(response.body().get("code").asString()).isEqualTo("project_archived");
		assertThat(eventCount(seeded)).isZero();
	}

	@Test
	void rejectsOversizeAndMalformedBatches() throws Exception {
		Seeded seeded = seedProject();
		String padding = "x".repeat(1_048_576);
		Response tooLarge = post(seeded.key(), batch("{\"event_name\":\"a\",\"properties\":{\"p\":\"" + padding + "\"}}"));
		assertThat(tooLarge.status()).isEqualTo(413);
		assertThat(tooLarge.body().get("code").asString()).isEqualTo("batch_too_large");

		// A gzip body is limited after decompression.
		ByteArrayOutputStream zipped = new ByteArrayOutputStream();
		try (GZIPOutputStream gzip = new GZIPOutputStream(zipped)) {
			gzip.write(batch("{\"event_name\":\"a\",\"properties\":{\"p\":\"" + padding + "\"}}")
				.getBytes(StandardCharsets.UTF_8));
		}
		assertThat(send("POST", seeded.key(), zipped.toByteArray(), "Content-Encoding", "gzip").status())
			.isEqualTo(413);

		String[] invalid = {
			"not json",
			"{\"batch_id\":\"" + UUID.randomUUID() + "\",\"sent_at\":\"" + Instant.now() + "\",\"events\":[]}",
			"{\"batch_id\":\"nope\",\"sent_at\":\"" + Instant.now() + "\",\"events\":[{\"event_name\":\"a\"}]}",
			"{\"batch_id\":\"" + UUID.randomUUID() + "\",\"sent_at\":\"soon\",\"events\":[{\"event_name\":\"a\"}]}",
			batch(java.util.Collections.nCopies(501, "{\"event_name\":\"a\"}").toArray(String[]::new))};
		for (String body : invalid) {
			Response response = post(seeded.key(), body);
			assertThat(response.status()).as(body.substring(0, Math.min(60, body.length()))).isEqualTo(400);
			assertThat(response.body().get("code").asString()).isEqualTo("invalid_batch");
		}
		assertThat(eventCount(seeded)).isZero();
	}

	@Test
	void acceptsGzipBody() throws Exception {
		Seeded seeded = seedProject();
		ByteArrayOutputStream zipped = new ByteArrayOutputStream();
		try (GZIPOutputStream gzip = new GZIPOutputStream(zipped)) {
			gzip.write(batch("{\"event_name\":\"a\"}").getBytes(StandardCharsets.UTF_8));
		}
		Response response = send("POST", seeded.key(), zipped.toByteArray(), "Content-Encoding", "gzip");
		assertThat(response.status()).isEqualTo(200);
		assertThat(eventCount(seeded)).isEqualTo(1);
	}

	@Test
	void reportsCorruptGzipAsInvalidBatchOnlyAfterTheKeyIsChecked() throws Exception {
		Seeded seeded = seedProject();
		byte[] notGzip = "this is not gzip".getBytes(StandardCharsets.UTF_8);
		Response response = send("POST", seeded.key(), notGzip, "Content-Encoding", "gzip");
		assertThat(response.status()).isEqualTo(400);
		assertThat(response.body().get("code").asString()).isEqualTo("invalid_batch");
		assertThat(response.body().get("detail").asString()).contains("gzip");

		ByteArrayOutputStream zipped = new ByteArrayOutputStream();
		try (GZIPOutputStream gzip = new GZIPOutputStream(zipped)) {
			gzip.write(batch("{\"event_name\":\"a\"}").getBytes(StandardCharsets.UTF_8));
		}
		byte[] whole = zipped.toByteArray();
		byte[] truncated = java.util.Arrays.copyOf(whole, whole.length - 10);
		Response cutOff = send("POST", seeded.key(), truncated, "Content-Encoding", "gzip");
		assertThat(cutOff.status()).isEqualTo(400);
		assertThat(cutOff.body().get("code").asString()).isEqualTo("invalid_batch");

		Response unauthenticated = send("POST", null, notGzip, "Content-Encoding", "gzip");
		assertThat(unauthenticated.status()).isEqualTo(401);
		assertThat(eventCount(seeded)).isZero();
	}

	@Test
	void rejectsNonObjectEventsAndBadActorIdsWithTheirOwnCodes() throws Exception {
		Seeded seeded = seedProject();
		Response response = post(seeded.key(), batch("42", "{\"event_name\":\"a\",\"actor_id\":\"" + "x".repeat(1025)
			+ "\"}", "{\"event_name\":\"a\",\"actor_id\":7}"));
		assertThat(response.status()).isEqualTo(200);
		JsonNode rejected = response.body().get("rejected");
		assertThat(rejected.get(0).get("code").asString()).isEqualTo("invalid_event");
		assertThat(rejected.get(1).get("code").asString()).isEqualTo("invalid_actor_id");
		assertThat(rejected.get(2).get("code").asString()).isEqualTo("invalid_actor_id");
	}

	@Test
	void replayedBatchIdInsertsOnlyOnce() throws Exception {
		Seeded seeded = seedProject();
		String body = batch(UUID.randomUUID(), Instant.now(), "{\"event_name\":\"a\"}", "{\"event_name\":\"\"}");

		Response first = post(seeded.key(), body);
		Response replay = post(seeded.key(), body);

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
		Seeded seeded = seedProject();
		// The client clock is 10 days behind: its timestamps are far outside the window until corrected.
		Instant clientNow = Instant.now().minus(10, ChronoUnit.DAYS);
		Response response = post(seeded.key(), batch(UUID.randomUUID(), clientNow,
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
		Seeded seeded = seedProject();
		String publicKey = addKey(seeded.projectId(), "PUBLIC", false, new String[] {"https://app.example.com"});
		String body = batch("{\"event_name\":\"page\"}").replaceFirst("\\{", "{\"api_key\":\"" + publicKey + "\",");

		Response ok = post(null, body, "Origin", "https://app.example.com");
		assertThat(ok.status()).isEqualTo(200);
		assertThat(ok.body().get("accepted").asInt()).isEqualTo(1);
		assertThat(post(null, body, "Origin", "https://evil.example.com").status()).isEqualTo(401);
		assertThat(post(null, body).status()).isEqualTo(401);
		assertThat(post(publicKey, batch("{\"event_name\":\"page\"}")).status()).isEqualTo(401);

		HttpResponse<String> preflight = HttpClient.newHttpClient().send(
			HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/ingest"))
				.method("OPTIONS", HttpRequest.BodyPublishers.noBody())
				.header("Origin", "https://app.example.com").header("Access-Control-Request-Method", "POST").build(),
			HttpResponse.BodyHandlers.ofString());
		assertThat(preflight.statusCode()).isEqualTo(200);
		assertThat(preflight.headers().firstValue("Access-Control-Allow-Origin")).contains("https://app.example.com");

		HttpResponse<String> deniedPreflight = HttpClient.newHttpClient().send(
			HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/ingest"))
				.method("OPTIONS", HttpRequest.BodyPublishers.noBody())
				.header("Origin", "https://evil.example.com").header("Access-Control-Request-Method", "POST").build(),
			HttpResponse.BodyHandlers.ofString());
		assertThat(deniedPreflight.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
	}

	@Test
	void recordsLastUsedAtOnce() throws Exception {
		Seeded seeded = seedProject();
		post(seeded.key(), batch("{\"event_name\":\"a\"}"));
		java.sql.Timestamp first = jdbcTemplate.queryForObject(
			"SELECT last_used_at FROM api_keys WHERE project_id = ?", java.sql.Timestamp.class, seeded.projectId());
		assertThat(first).isNotNull();
		post(seeded.key(), batch("{\"event_name\":\"a\"}"));
		java.sql.Timestamp second = jdbcTemplate.queryForObject(
			"SELECT last_used_at FROM api_keys WHERE project_id = ?", java.sql.Timestamp.class, seeded.projectId());
		assertThat(second).isEqualTo(first);
	}
}

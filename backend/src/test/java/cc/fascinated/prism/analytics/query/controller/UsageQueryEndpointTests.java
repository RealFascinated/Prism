package cc.fascinated.prism.analytics.query.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import tools.jackson.databind.JsonNode;

/**
 * Usage-source queries against real {@code project_usage} rows. With {@code day} the UTC date ten days ago:
 * <pre>
 * project web:   day+1 events 100 / 1000 bytes / 10 batches / 1 rejected, day+3 events 50 / 500 / 5 / 0
 * project other: day+1 events 7777
 * </pre>
 * The days are in the past so that a flush of live counters cannot touch them.
 */
class UsageQueryEndpointTests extends IntegrationTestBase {

	private static final LocalDate DAY = LocalDate.now(ZoneOffset.UTC).minusDays(10);

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;

	private AccountFixtures accounts;
	private Account owner;
	private UUID orgId;
	private UUID projectId;
	private UUID otherProjectId;

	@BeforeEach
	void seed() throws Exception {
		accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		owner = accounts.signUp();
		orgId = accounts.createOrg(owner);
		projectId = createProject("web");
		otherProjectId = createProject("other");
		usage(projectId, DAY.plusDays(1), 100, 1000, 10, 1);
		usage(projectId, DAY.plusDays(3), 50, 500, 5, 0);
		usage(otherProjectId, DAY.plusDays(1), 7777, 1, 1, 0);
	}

	private UUID createProject(String slug) throws Exception {
		Reply reply = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"" + slug + "\",\"slug\":\"" + slug + "\"}");
		assertThat(reply.status()).isEqualTo(201);
		return UUID.fromString(reply.body().get("id").asString());
	}

	private void usage(UUID project, LocalDate day, long events, long rawBytes, long batches, long rejectedEvents) {
		jdbcTemplate.update("INSERT INTO project_usage (project_id, day, events, raw_bytes, batches, rejected_events) "
			+ "VALUES (?, ?, ?, ?, ?, ?)", project, day, events, rawBytes, batches, rejectedEvents);
	}

	private static String instant(LocalDate day, int hour) {
		return day.atStartOfDay().plusHours(hour).toInstant(ZoneOffset.UTC).toString();
	}

	private String body(String extra, String from, String to) {
		return "{\"source\":\"usage\"," + extra + ",\"from\":\"" + from + "\",\"to\":\"" + to + "\"}";
	}

	private Reply query(UUID project, String extra) throws Exception {
		return owner.client().post("/api/v1/projects/" + project + "/query",
			body(extra, instant(DAY, 0), instant(DAY.plusDays(5), 0)));
	}

	private void assertInvalid(String extra, String messagePart) throws Exception {
		Reply reply = query(projectId, extra);
		assertThat(reply.status()).as(extra).isEqualTo(400);
		assertThat(reply.body().get("code").asString()).isEqualTo("invalid_query");
		assertThat(reply.body().get("detail").asString()).contains(messagePart);
	}

	private static String values(JsonNode series) {
		return series.get("values").toString();
	}

	@Test
	void aTimeSeriesHasOneBucketPerUtcDayAndZeroForDaysAfterTheFirstUsage() throws Exception {
		Reply reply = query(projectId, "\"aggregation\":\"sum\",\"property\":\"events\"");

		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		assertThat(reply.body().get("interval").asString()).isEqualTo("1d");
		assertThat(reply.body().get("timestamps").size()).isEqualTo(5);
		assertThat(reply.body().get("timestamps").get(0).asLong())
			.isEqualTo(DAY.atStartOfDay().toEpochSecond(ZoneOffset.UTC));
		assertThat(reply.body().get("series")).hasSize(1);
		assertThat(values(reply.body().get("series").get(0))).isEqualTo("[null,100.0,0.0,50.0,0.0]");
	}

	@Test
	void everyCounterCanBeSummedAndAnExplicitDayIntervalMatchesAuto() throws Exception {
		String rawBytes = values(query(projectId, "\"aggregation\":\"sum\",\"property\":\"raw_bytes\",\"interval\":\"1d\"")
			.body().get("series").get(0));
		String batches = values(query(projectId, "\"aggregation\":\"sum\",\"property\":\"batches\",\"interval\":\"auto\"")
			.body().get("series").get(0));
		String rejected = values(query(projectId, "\"aggregation\":\"sum\",\"property\":\"rejected_events\"")
			.body().get("series").get(0));

		assertThat(rawBytes).isEqualTo("[null,1000.0,0.0,500.0,0.0]");
		assertThat(batches).isEqualTo("[null,10.0,0.0,5.0,0.0]");
		assertThat(rejected).isEqualTo("[null,1.0,0.0,0.0,0.0]");
	}

	@Test
	void onlyDaysThatStartInsideTheRangeCount() throws Exception {
		Reply reply = owner.client().post("/api/v1/projects/" + projectId + "/query",
			body("\"aggregation\":\"sum\",\"property\":\"events\"", instant(DAY.plusDays(1), 5),
				instant(DAY.plusDays(3), 3)));

		assertThat(reply.body().get("timestamps").size()).isEqualTo(2);
		assertThat(reply.body().get("timestamps").get(0).asLong())
			.isEqualTo(DAY.plusDays(2).atStartOfDay().toEpochSecond(ZoneOffset.UTC));
		assertThat(values(reply.body().get("series").get(0))).isEqualTo("[null,50.0]");
	}

	@Test
	void aRangeOfThirtyDaysCoversThirtyDaysAndThePreviousPeriodSharesNoDay() throws Exception {
		long hour = 3600;
		long now = LocalDate.now(ZoneOffset.UTC).atStartOfDay().toEpochSecond(ZoneOffset.UTC) + 14 * hour;
		String to = Instant.ofEpochSecond(now).toString();
		String from = Instant.ofEpochSecond(now - 30 * 86_400).toString();
		String previousFrom = Instant.ofEpochSecond(now - 60 * 86_400).toString();

		Reply current = owner.client().post("/api/v1/projects/" + projectId + "/query",
			body("\"aggregation\":\"sum\",\"property\":\"events\"", from, to));
		Reply previous = owner.client().post("/api/v1/projects/" + projectId + "/query",
			body("\"aggregation\":\"sum\",\"property\":\"events\"", previousFrom, from));

		assertThat(current.body().get("timestamps").size()).isEqualTo(30);
		assertThat(previous.body().get("timestamps").size()).isEqualTo(30);
		long lastPrevious = previous.body().get("timestamps").get(29).asLong();
		assertThat(current.body().get("timestamps").get(0).asLong()).isEqualTo(lastPrevious + 86_400);
	}

	@Test
	void aTableHasOneRowWithAColumnPerCounter() throws Exception {
		Reply reply = query(projectId, "\"metrics\":[{\"key\":\"events\",\"aggregation\":\"sum\",\"property\":\"events\"},"
			+ "{\"key\":\"bytes\",\"aggregation\":\"sum\",\"property\":\"raw_bytes\"}]");

		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		assertThat(reply.body().get("columns").toString())
			.isEqualTo("[{\"key\":\"events\",\"type\":\"metric\"},{\"key\":\"bytes\",\"type\":\"metric\"}]");
		assertThat(reply.body().get("rows").toString()).isEqualTo("[[150.0,1500.0]]");
		assertThat(reply.body().get("total_rows").asLong()).isEqualTo(1);
		assertThat(reply.body().get("truncated").asBoolean()).isFalse();
	}

	@Test
	void aTableOverAnEmptyRangeIsZero() throws Exception {
		Reply reply = owner.client().post("/api/v1/projects/" + projectId + "/query", body(
			"\"metrics\":[{\"key\":\"events\",\"aggregation\":\"sum\",\"property\":\"events\"}]",
			instant(DAY.minusDays(20), 0), instant(DAY.minusDays(10), 0)));

		assertThat(reply.body().get("rows").toString()).isEqualTo("[[0.0]]");
	}

	@Test
	void usageIsScopedToTheProjectInThePath() throws Exception {
		Reply other = query(otherProjectId, "\"aggregation\":\"sum\",\"property\":\"events\"");

		assertThat(values(other.body().get("series").get(0))).isEqualTo("[null,7777.0,0.0,0.0,0.0]");
	}

	@Test
	void aNonMemberCannotReadUsage() throws Exception {
		Account stranger = accounts.signUp();

		Reply reply = stranger.client().post("/api/v1/projects/" + projectId + "/query",
			body("\"aggregation\":\"sum\",\"property\":\"events\"", instant(DAY, 0), instant(DAY.plusDays(5), 0)));

		assertThat(reply.status()).isEqualTo(404);
	}

	@Test
	void unsupportedQueryPartsAreRejected() throws Exception {
		String sum = "\"aggregation\":\"sum\",\"property\":\"events\"";
		assertInvalid(sum + ",\"interval\":\"1h\"", "interval");
		assertInvalid(sum + ",\"interval\":\"12h\"", "interval");
		assertInvalid(sum + ",\"event_name\":\"x\"", "event_name");
		assertInvalid(sum + ",\"group_by\":[\"actor_id\"]", "group_by");
		assertInvalid(sum + ",\"filters\":[{\"property\":\"a\",\"op\":\"eq\",\"value\":\"b\"}]", "filters");
		assertInvalid(sum + ",\"cohort\":{\"event_name\":\"x\"}", "cohort");
		assertInvalid(sum + ",\"inner\":{\"group_by\":[\"actor_id\"],\"aggregation\":\"count\"}", "inner");
		assertInvalid("\"aggregation\":\"avg\",\"property\":\"events\"", "sum");
		assertInvalid("\"aggregation\":\"count\"", "sum");
		assertInvalid("\"aggregation\":\"sum\"", "property");
		assertInvalid("\"aggregation\":\"sum\",\"property\":\"bytes\"", "property must be one of");
		assertInvalid("\"property\":\"events\"", "aggregation or metrics");
		assertInvalid("\"metrics\":[{\"key\":\"a\",\"aggregation\":\"count\"}]", "metrics[0].aggregation");
		assertInvalid("\"metrics\":[{\"key\":\"a\",\"aggregation\":\"sum\",\"property\":\"nope\"}]", "metrics[0].property");
		assertInvalid("\"metrics\":[{\"key\":\"a\",\"aggregation\":\"sum\",\"property\":\"events\"}],\"limit\":1", "limit");
		assertInvalid("\"metrics\":[{\"key\":\"a\",\"aggregation\":\"sum\",\"property\":\"events\"}],\"interval\":\"1d\"",
			"interval");
	}

	@Test
	void anUnknownSourceIsRejected() throws Exception {
		Reply reply = owner.client().post("/api/v1/projects/" + projectId + "/query",
			"{\"source\":\"nope\",\"aggregation\":\"count\",\"event_name\":\"x\",\"from\":\"" + instant(DAY, 0)
				+ "\",\"to\":\"" + instant(DAY.plusDays(1), 0) + "\"}");

		assertThat(reply.status()).isEqualTo(400);
		assertThat(reply.body().get("detail").asString()).contains("source must be one of: events, usage");
	}

	@Test
	void theRangeAndBucketGuardsApply() throws Exception {
		Reply tooLong = owner.client().post("/api/v1/projects/" + projectId + "/query", body(
			"\"aggregation\":\"sum\",\"property\":\"events\"", instant(DAY.minusDays(500), 0), instant(DAY, 0)));
		assertThat(tooLong.status()).isEqualTo(400);
		assertThat(tooLong.body().get("detail").asString()).contains("at most 400 days");

		Reply backwards = owner.client().post("/api/v1/projects/" + projectId + "/query", body(
			"\"aggregation\":\"sum\",\"property\":\"events\"", instant(DAY.plusDays(2), 0), instant(DAY, 0)));
		assertThat(backwards.status()).isEqualTo(400);
		assertThat(backwards.body().get("detail").asString()).contains("from must be before to");

		Reply longestRange = owner.client().post("/api/v1/projects/" + projectId + "/query", body(
			"\"aggregation\":\"sum\",\"property\":\"events\"", instant(DAY.minusDays(390), 0), instant(DAY, 0)));
		assertThat(longestRange.status()).isEqualTo(200);
		assertThat(longestRange.body().get("timestamps").size()).isEqualTo(390);
	}
}

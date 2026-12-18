package cc.fascinated.prism.analytics.query.controller;

import static cc.fascinated.prism.support.TestJson.values;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.UsageFixtures;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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

	private Account owner;
	private UUID orgId;
	private UUID projectId;
	private UUID otherProjectId;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		owner = accounts().signUp();
		orgId = accounts().createOrg(owner);
		projectId = ProjectFixtures.createProject(owner, orgId, "web");
		otherProjectId = ProjectFixtures.createProject(owner, orgId, "other");
		UsageFixtures.projectUsage(jdbcTemplate, projectId, DAY.plusDays(1), 100, 1000, 10, 1);
		UsageFixtures.projectUsage(jdbcTemplate, projectId, DAY.plusDays(3), 50, 500, 5, 0);
		UsageFixtures.projectUsage(jdbcTemplate, otherProjectId, DAY.plusDays(1), 7777, 1, 1, 0);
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

	@Test
	void aTimeSeriesHasOneBucketPerUtcDayAndZeroForDaysAfterTheFirstUsage() throws Exception {
		Reply reply = query(projectId, "\"aggregation\":\"sum\",\"property\":\"events\"");

		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		assertThat(reply.body().get("interval").asString()).isEqualTo("1d");
		assertThat(reply.body().get("timestamps").size()).isEqualTo(5);
		assertThat(reply.body().get("timestamps").get(0).asLong())
			.isEqualTo(DAY.atStartOfDay().toEpochSecond(ZoneOffset.UTC));
		assertThat(reply.body().get("series")).hasSize(1);
		assertThat(values(reply.body().get("series").get(0))).containsExactly(null, 100.0, 0.0, 50.0, 0.0);
	}

	@Test
	void onlyDaysThatStartInsideTheRangeCount() throws Exception {
		Reply reply = owner.client().post("/api/v1/projects/" + projectId + "/query",
			body("\"aggregation\":\"sum\",\"property\":\"events\"", instant(DAY.plusDays(1), 5),
				instant(DAY.plusDays(3), 3)));

		assertThat(reply.body().get("timestamps").size()).isEqualTo(2);
		assertThat(reply.body().get("timestamps").get(0).asLong())
			.isEqualTo(DAY.plusDays(2).atStartOfDay().toEpochSecond(ZoneOffset.UTC));
		assertThat(values(reply.body().get("series").get(0))).containsExactly(null, 50.0);
	}

	@Test
	void aTableHasOneRowWithAColumnPerCounter() throws Exception {
		Reply reply = query(projectId, "\"metrics\":[{\"key\":\"events\",\"aggregation\":\"sum\",\"property\":\"events\"},"
			+ "{\"key\":\"bytes\",\"aggregation\":\"sum\",\"property\":\"raw_bytes\"},"
			+ "{\"key\":\"batches\",\"aggregation\":\"sum\",\"property\":\"batches\"},"
			+ "{\"key\":\"rejected\",\"aggregation\":\"sum\",\"property\":\"rejected_events\"}]");

		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		assertThat(reply.body().get("columns").toString()).isEqualTo("[{\"key\":\"events\",\"type\":\"metric\"},"
			+ "{\"key\":\"bytes\",\"type\":\"metric\"},{\"key\":\"batches\",\"type\":\"metric\"},"
			+ "{\"key\":\"rejected\",\"type\":\"metric\"}]");
		assertThat(reply.body().get("rows").toString()).isEqualTo("[[150.0,1500.0,15.0,1.0]]");
		assertThat(reply.body().get("total_rows").asLong()).isEqualTo(1);
		assertThat(reply.body().get("truncated").asBoolean()).isFalse();
	}

	@Test
	void usageIsScopedToTheProjectInThePath() throws Exception {
		Reply other = query(otherProjectId, "\"aggregation\":\"sum\",\"property\":\"events\"");

		assertThat(values(other.body().get("series").get(0))).containsExactly(null, 7777.0, 0.0, 0.0, 0.0);
	}

	@Test
	void regressionAFractionalStartDoesNotIncludeTheDayItStartedIn() throws Exception {
		Reply reply = owner.client().post("/api/v1/projects/" + projectId + "/query",
			body("\"aggregation\":\"sum\",\"property\":\"events\"", DAY.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)
				.plusMillis(500).toString(), instant(DAY.plusDays(5), 0)));

		assertThat(reply.body().get("timestamps").get(0).asLong())
			.isEqualTo(DAY.plusDays(2).atStartOfDay().toEpochSecond(ZoneOffset.UTC));
		assertThat(values(reply.body().get("series").get(0))).containsExactly(null, 50.0, 0.0);
	}
}

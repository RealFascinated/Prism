package cc.fascinated.prism.analytics.query.controller;

import static cc.fascinated.prism.support.Problems.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.EventFixtures;
import cc.fascinated.prism.support.IngestClient;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.MetricFixtures;
import cc.fascinated.prism.support.ProjectFixtures;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The batch contract: results in request order, a failing item isolated in its own slot, the item cap, the project
 * scope and identical items answered once. Each answer is the one the single query endpoint gives.
 */
class QueryBatchEndpointTests extends IntegrationTestBase {

	private static final Instant START = Instant.now().truncatedTo(ChronoUnit.DAYS).minus(1, ChronoUnit.DAYS);

	private Account owner;
	private UUID projectId;
	private UUID otherProjectId;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		projectId = ProjectFixtures.createProject(owner, orgId, "web");
		otherProjectId = ProjectFixtures.createProject(owner, orgId, "other");
		EventFixtures.ingest(port, jdbcTemplate, projectId, event(600), event(1200), event(1800));
		EventFixtures.ingest(port, jdbcTemplate, otherProjectId, event(600));
		IngestClient.Response metrics = new IngestClient(port).post(ProjectFixtures.secretKey(jdbcTemplate, projectId),
			MetricFixtures.batch(List.of(MetricFixtures.gauge("memory_bytes", Map.of(), START.plusSeconds(900), 300))));
		assertThat(metrics.status()).isEqualTo(200);
	}

	private static String event(int offsetSeconds) {
		return "{\"event_name\":\"purchase\",\"timestamp\":\"" + START.plusSeconds(offsetSeconds) + "\",\"properties\":{}}";
	}

	private static String range() {
		return "\"from\":\"" + START + "\",\"to\":\"" + START.plus(1, ChronoUnit.DAYS) + "\",\"interval\":\"1d\"";
	}

	private static String count(String eventName) {
		return "{\"event_name\":\"" + eventName + "\",\"aggregation\":\"count\"," + range() + "}";
	}

	private static String gauge() {
		return "{\"source\":\"metrics\",\"metric\":\"memory_bytes\",\"aggregation\":\"max\"," + range() + "}";
	}

	private Reply batch(UUID project, Account caller, String... queries) throws Exception {
		return caller.client().post("/api/v1/projects/" + project + "/query/batch",
			"{\"queries\":[" + String.join(",", queries) + "]}");
	}

	private JsonNode single(String query) throws Exception {
		Reply reply = owner.client().post("/api/v1/projects/" + projectId + "/query", query);
		assertThat(reply.status()).isEqualTo(200);
		return reply.body();
	}

	private static String series(JsonNode response) {
		return response.get("series").toString();
	}

	@Test
	void answersEveryQueryInOrderAndIsolatesFailures() throws Exception {
		String invalid = "{\"event_name\":\"purchase\",\"aggregation\":\"nonsense\"," + range() + "}";
		Reply reply = batch(projectId, owner, count("purchase"), invalid, gauge(), count("purchase"), count("missing"));

		assertThat(reply.status()).isEqualTo(200);
		JsonNode results = reply.body().get("results");
		assertThat(results).hasSize(5);
		assertThat(series(results.get(0).get("response"))).isEqualTo(series(single(count("purchase"))));
		assertThat(results.get(1).has("response")).isFalse();
		assertThat(results.get(1).get("error").get("status").asInt()).isEqualTo(400);
		assertThat(results.get(1).get("error").get("code").asString()).isEqualTo("invalid_query");
		assertThat(series(results.get(2).get("response"))).isEqualTo(series(single(gauge())));
		assertThat(results.get(3)).isEqualTo(results.get(0));
		assertThat(series(results.get(4).get("response"))).isEqualTo(series(single(count("missing"))));
	}

	@Test
	void everyQueryReadsTheProjectOfThePathAndNeedsAccessToIt() throws Exception {
		JsonNode own = batch(projectId, owner, count("purchase")).body().get("results").get(0).get("response");
		JsonNode other = batch(otherProjectId, owner, count("purchase")).body().get("results").get(0).get("response");

		assertThat(series(own)).isNotEqualTo(series(other));
		assertProblem(batch(projectId, accounts().signUp(), count("purchase")), 404, "project_not_found");
	}

	@Test
	void refusesAnEmptyBatchAndMoreQueriesThanTheLimit() throws Exception {
		assertProblem(batch(projectId, owner), 400, "invalid_query");
		assertProblem(batch(projectId, owner, Collections.nCopies(51, count("purchase")).toArray(String[]::new)), 400,
			"batch_too_large");
	}
}

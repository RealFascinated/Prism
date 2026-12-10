package cc.fascinated.prism.analytics.dashboard.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.EventFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The code-defined project overview: served to viewers, and every panel's own query answers against real events and
 * usage rows.
 */
class OverviewDashboardEndpointTests extends IntegrationTestBase {

	private static final Instant H0 = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(5, ChronoUnit.HOURS);
	private static final int MAX_REQUEST_LATENCY_SECONDS = 5;
	private static final LocalDate DAY = LocalDate.now(ZoneOffset.UTC).minusDays(10);

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;

	private AccountFixtures accounts;
	private Account owner;
	private UUID projectId;

	@BeforeEach
	void seed() throws Exception {
		accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		Reply project = owner.client().post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"Web\",\"slug\":\"web\"}");
		projectId = UUID.fromString(project.body().get("id").asString());
		EventFixtures.ingest(port, jdbcTemplate, projectId, event("login", "a1", 600), event("login", "a2", 1200),
			event("login", "a1", 1800), event("purchase", "a2", 2400), event("purchase", null, 3000));
		jdbcTemplate.update("INSERT INTO project_usage (project_id, day, events, raw_bytes, batches, rejected_events) "
			+ "VALUES (?, ?, 5, 2048, 2, 3)", projectId, DAY);
	}

	private static String event(String name, String actor, int seconds) {
		return "{\"event_name\":\"" + name + "\",\"timestamp\":\"" + H0.plusSeconds(seconds) + "\""
			+ (actor == null ? "" : ",\"actor_id\":\"" + actor + "\"") + "}";
	}

	private JsonNode panelResult(JsonNode definition, String panelId) throws Exception {
		boolean usage = "usage".equals(panelQuery(definition, panelId).path("source").asString());
		return panelResult(definition, panelId, usage ? DAY.plusDays(2).atStartOfDay().toInstant(ZoneOffset.UTC)
			: Instant.now());
	}

	private static JsonNode panelQuery(JsonNode definition, String panelId) {
		for (JsonNode panel : definition.get("panels")) {
			if (panelId.equals(panel.get("id").asString())) {
				return panel.get("query");
			}
		}
		throw new AssertionError("no panel " + panelId);
	}

	private JsonNode panelResult(JsonNode definition, String panelId, Instant to) throws Exception {
		for (JsonNode panel : definition.get("panels")) {
			if (panelId.equals(panel.get("id").asString())) {
				ObjectNode query = (ObjectNode) panel.get("query").deepCopy();
				query.put("from", DAY.minusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).toString());
				query.put("to", to.toString());
				Reply reply = owner.client().post("/api/v1/projects/" + projectId + "/query", query.toString());
				assertThat(reply.status()).as(panelId + " " + reply.body()).isEqualTo(200);
				return reply.body();
			}
		}
		throw new AssertionError("no panel " + panelId);
	}

	private static double onlyCell(JsonNode result) {
		return result.get("rows").get(0).get(0).asDouble();
	}

	private static double sum(JsonNode result) {
		double total = 0;
		for (JsonNode value : result.get("series").get(0).get("values")) {
			total += value.asDouble();
		}
		return total;
	}

	@Test
	void viewersGetTheDefinitionAndNonMembersDoNot() throws Exception {
		Reply reply = owner.client().get("/api/v1/projects/" + projectId + "/overview-dashboard");

		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body().get("schema_version").asInt()).isEqualTo(13);
		assertThat(accounts.signUp().client().get("/api/v1/projects/" + projectId + "/overview-dashboard").status())
			.isEqualTo(404);
	}

	@Test
	void everyPanelQueryAnswersWithTheProjectsFigures() throws Exception {
		JsonNode definition = owner.client().get("/api/v1/projects/" + projectId + "/overview-dashboard").body();

		assertThat(sum(panelResult(definition, "events"))).isEqualTo(5);
		assertThat(sum(panelResult(definition, "data_received"))).isEqualTo(2048);
		assertThat(sum(panelResult(definition, "batches"))).isEqualTo(2);
		assertThat(sum(panelResult(definition, "rejected_events"))).isEqualTo(3);
		assertThat(sum(panelResult(definition, "events_per_day"))).isEqualTo(5);
		assertThat(onlyCell(panelResult(definition, "unique_actors"))).isEqualTo(2);
		assertThat(onlyCell(panelResult(definition, "event_types"))).isEqualTo(2);
		double firstEvent = onlyCell(panelResult(definition, "first_event"));
		double lastEvent = onlyCell(panelResult(definition, "last_event"));
		// Ingest shifts a batch's timestamps by its request latency (received - sent_at), so the absolute times are only
		// bounded; the shared shift cancels out of the span between the two events.
		assertThat(firstEvent).isBetween((double) H0.plusSeconds(600).toEpochMilli(),
			(double) H0.plusSeconds(600).plusSeconds(MAX_REQUEST_LATENCY_SECONDS).toEpochMilli());
		assertThat(lastEvent - firstEvent).isEqualTo(2400_000.0);
		JsonNode top = panelResult(definition, "top_events");
		assertThat(top.get("rows").toString()).isEqualTo("[[\"login\",3.0],[\"purchase\",2.0]]");
	}

	@Test
	void firstAndLastEventAreNullWithoutEvents() throws Exception {
		jdbcTemplate.update("DELETE FROM project_usage WHERE project_id = ?", projectId);
		JsonNode definition = owner.client().get("/api/v1/projects/" + projectId + "/overview-dashboard").body();
		Reply reply = owner.client().post("/api/v1/projects/" + projectId + "/query",
			"{\"filters\":[{\"property\":\"event_name\",\"op\":\"eq\",\"value\":\"missing\"}],"
				+ "\"metrics\":[{\"key\":\"first\",\"aggregation\":\"first_seen\"}],\"from\":\"" + H0 + "\",\"to\":\""
				+ H0.plusSeconds(3600) + "\"}");

		assertThat(definition.get("panels").size()).isPositive();
		assertThat(reply.body().get("rows").toString()).isEqualTo("[[null]]");
	}
}

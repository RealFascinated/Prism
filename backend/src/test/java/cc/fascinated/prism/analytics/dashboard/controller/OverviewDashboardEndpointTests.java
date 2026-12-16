package cc.fascinated.prism.analytics.dashboard.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigrator;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.EventFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.UsageFixtures;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

	private Account owner;
	private UUID projectId;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		Reply project = owner.client().post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"Web\",\"slug\":\"web\"}");
		projectId = UUID.fromString(project.body().get("id").asString());
		EventFixtures.ingest(port, jdbcTemplate, projectId, event("login", "a1", 600), event("login", "a2", 1200),
			event("login", "a1", 1800), event("purchase", "a2", 2400), event("purchase", null, 3000));
		UsageFixtures.projectUsage(jdbcTemplate, projectId, DAY, 5, 2048, 2, 3);
	}

	private static String event(String name, String actor, int seconds) {
		return "{\"event_name\":\"" + name + "\",\"timestamp\":\"" + H0.plusSeconds(seconds) + "\""
			+ (actor == null ? "" : ",\"actor_kind\":\"actor\",\"actor_id\":\"" + actor + "\"") + "}";
	}

	private JsonNode panelResult(JsonNode definition, String panelId, Instant from, Instant to) throws Exception {
		for (JsonNode panel : definition.get("panels")) {
			if (panelId.equals(panel.get("id").asString())) {
				ObjectNode query = (ObjectNode) panel.get("query").deepCopy();
				query.put("from", from.toString());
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
		assertThat(reply.body().get("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
		assertThat(accounts().signUp().client().get("/api/v1/projects/" + projectId + "/overview-dashboard").status())
			.isEqualTo(404);
	}

	@Test
	void everyPanelQueryAnswersWithTheProjectsFigures() throws Exception {
		JsonNode definition = owner.client().get("/api/v1/projects/" + projectId + "/overview-dashboard").body();
		Instant from = DAY.minusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
		Instant usageTo = DAY.plusDays(2).atStartOfDay().toInstant(ZoneOffset.UTC);
		Instant eventsTo = Instant.now();

		assertThat(sum(panelResult(definition, "events", from, usageTo))).isEqualTo(5);
		assertThat(sum(panelResult(definition, "data_received", from, usageTo))).isEqualTo(2048);
		assertThat(sum(panelResult(definition, "batches", from, usageTo))).isEqualTo(2);
		assertThat(sum(panelResult(definition, "rejected_events", from, usageTo))).isEqualTo(3);
		assertThat(sum(panelResult(definition, "events_per_day", from, usageTo))).isEqualTo(5);
		assertThat(onlyCell(panelResult(definition, "unique_actors", from, eventsTo))).isEqualTo(2);
		assertThat(onlyCell(panelResult(definition, "event_types", from, eventsTo))).isEqualTo(2);
		double firstEvent = onlyCell(panelResult(definition, "first_event", from, eventsTo));
		double lastEvent = onlyCell(panelResult(definition, "last_event", from, eventsTo));
		// Ingest shifts a batch's timestamps by its request latency (received - sent_at), so the absolute times are only
		// bounded; the shared shift cancels out of the span between the two events.
		assertThat(firstEvent).isBetween((double) H0.plusSeconds(600).toEpochMilli(),
			(double) H0.plusSeconds(600).plusSeconds(MAX_REQUEST_LATENCY_SECONDS).toEpochMilli());
		assertThat(lastEvent - firstEvent).isEqualTo(2400_000.0);
		JsonNode top = panelResult(definition, "top_events", from, eventsTo);
		List<String> topEventNames = new ArrayList<>();
		List<Double> topEventCounts = new ArrayList<>();
		for (JsonNode row : top.get("rows")) {
			topEventNames.add(row.get(0).asString());
			topEventCounts.add(row.get(1).asDouble());
		}
		assertThat(topEventNames).containsExactly("login", "purchase");
		assertThat(topEventCounts).containsExactly(3.0, 2.0);
	}

	@Test
	void firstAndLastEventAreNullWithoutEvents() throws Exception {
		JsonNode definition = owner.client().get("/api/v1/projects/" + projectId + "/overview-dashboard").body();
		Instant from = DAY.minusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
		Instant to = DAY.atStartOfDay().toInstant(ZoneOffset.UTC);

		for (String panelId : new String[] {"first_event", "last_event"}) {
			JsonNode result = panelResult(definition, panelId, from, to);
			assertThat(result.get("rows").get(0).get(0).isNull()).as(panelId).isTrue();
		}
	}
}

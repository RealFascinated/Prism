package cc.fascinated.prism.analytics.actor.controller;

import static cc.fascinated.prism.support.Problems.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.ActorFixtures.EventRow;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.EventFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.TestActorEngine;
import com.clickhouse.client.api.Client;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import tools.jackson.databind.JsonNode;

/**
 * Trait profiles read from {@code prism.actor_traits} snapshots that went in through the ingest endpoint. Each test
 * sends its snapshots in its own batch and reads the profile through the endpoint as the project's owner.
 */
class ActorProfileEndpointTests extends IntegrationTestBase {

	private static final String OLDER_REVISION = "018f3c2a-7b8c-7d4e-9f10-000000000001";
	private static final String NEWER_REVISION = "018f3c2a-7b8c-7d4e-9f10-000000000002";
	private static final String PLAYER_UUID = "123e4567-e89b-42d3-a456-426614174000";
	private static final String SERVER_UUID = "018f3c2a-7b8c-7d4e-9f10-0123456789ab";
	private static final String ON_SERVER = "{\"server\":\"" + SERVER_UUID + "\"}";
	private static final String QUIET_UUID = "223e4567-e89b-42d3-a456-426614174000";
	private static final String NETWORK_ONLY_UUID = "323e4567-e89b-42d3-a456-426614174000";
	private static final long ONE_HOUR_MILLIS = 3_600_000L;
	private static final long TWENTY_MINUTES_MILLIS = 1_200_000L;

	@Autowired
	private ApplicationContext context;

	@Autowired
	private Client client;

	private Account owner;
	private UUID orgId;
	private UUID projectId;
	private Instant now;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		owner = accounts().signUp();
		orgId = accounts().createOrg(owner);
		projectId = ProjectFixtures.createProject(owner, orgId, "web", "web", null, "web");
		now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
	}

	@Test
	void playerSearchRanksExactNamesAndScopesPartialNamesAndIdsToTheProject() throws Exception {
		UUID project = ProjectFixtures.createProject(owner, orgId, "search", "search", null, "minecraft");
		UUID other = ProjectFixtures.createProject(owner, orgId, "other", "other", null, "minecraft");
		registerServer(project, SERVER_UUID);
		registerServer(other, SERVER_UUID);
		Instant observed = now.minus(1, ChronoUnit.HOURS);
		ingest(project, playerTrait(PLAYER_UUID, observed),
			playerTrait(QUIET_UUID, observed).replace("Steve", "ASteve"));
		ingest(other, playerTrait(NETWORK_ONLY_UUID, observed));
		String path = "/api/v1/projects/" + project + "/actors/players?query=";
		JsonNode matches = owner.client().get(path + "sTeVe").body();
		assertThat(matches.size()).isEqualTo(2);
		assertThat(matches.get(0).get("actor_id").asString()).isEqualTo(PLAYER_UUID);
		assertThat(matches.get(1).get("name").asString()).isEqualTo("ASteve");
		JsonNode byId = owner.client().get(path + "223E4567").body();
		assertThat(byId.size()).isEqualTo(1);
		assertThat(byId.get(0).get("actor_id").asString()).isEqualTo(QUIET_UUID);
	}

	@Test
	void theNewestSnapshotReplacesTheWholeProfile() throws Exception {
		ingest(projectId, snapshot("actor", "a1", now.minus(2, ChronoUnit.HOURS), OLDER_REVISION,
			"\"rank\":\"1\",\"plan\":\"free\",\"region\":\"eu\""));
		ingest(projectId, snapshot("actor", "a1", now.minus(1, ChronoUnit.HOURS), NEWER_REVISION,
			"\"rank\":\"2\",\"region\":\"us\""));

		JsonNode current = profile(projectId, "actor", "a1");
		assertThat(Instant.parse(current.get("observed_at").asString()))
			.isCloseTo(now.minus(1, ChronoUnit.HOURS), within(1, ChronoUnit.SECONDS));
		assertThat(current.get("traits").propertyNames()).containsExactlyInAnyOrder("rank", "region");
		assertThat(current.get("traits").get("rank").asString()).isEqualTo("2");
	}

	@Test
	void regressionAnOlderOrRetriedSnapshotNeverReplacesANewerOne() throws Exception {
		Instant newer = now.minus(1, ChronoUnit.HOURS);
		Instant older = now.minus(2, ChronoUnit.HOURS);
		ingest(projectId, snapshot("actor", "a1", newer, NEWER_REVISION, "\"rank\":\"2\""));
		ingest(projectId, snapshot("actor", "a1", older, NEWER_REVISION, "\"rank\":\"1\""));

		JsonNode current = profile(projectId, "actor", "a1");
		assertThat(current.get("traits").get("rank").asString()).isEqualTo("2");
		assertThat(Instant.parse(current.get("observed_at").asString())).isCloseTo(newer, within(1, ChronoUnit.SECONDS));

		ingest(projectId, snapshot("actor", "a2", newer, OLDER_REVISION, "\"rank\":\"1\""),
			snapshot("actor", "a2", newer, NEWER_REVISION, "\"rank\":\"2\""),
			snapshot("actor", "a2", older, NEWER_REVISION, "\"rank\":\"0\""));
		assertThat(profile(projectId, "actor", "a2").get("traits").get("rank").asString()).isEqualTo("2");
	}

	@Test
	void theKindAndTheProjectAreIsolated() throws Exception {
		ingest(projectId, snapshot("actor", "a1", now.minus(1, ChronoUnit.HOURS), OLDER_REVISION, "\"rank\":\"1\""));
		ingest(projectId, snapshot("visitor", "a1", now.minus(1, ChronoUnit.HOURS), OLDER_REVISION,
			"\"visitor_id\":\"a1\",\"rank\":\"vip\""));
		UUID otherProjectId = ProjectFixtures.createProject(owner, orgId, "web-other");
		ingest(otherProjectId, snapshot("actor", "a1", now.minus(1, ChronoUnit.HOURS), NEWER_REVISION, "\"rank\":\"9\""));

		assertThat(profile(projectId, "actor", "a1").get("traits").get("rank").asString()).isEqualTo("1");
		assertThat(profile(projectId, "visitor", "a1").get("traits").get("rank").asString()).isEqualTo("vip");
		assertThat(profile(otherProjectId, "actor", "a1").get("traits").get("rank").asString()).isEqualTo("9");
		new TestActorEngine(context, now).publish(projectId);
		assertProblem(profileReply(projectId, "actor", "b2"), 404, "actor_profile_not_found");
	}

	@Test
	void thePartitionKeyAndRevisionAreLeftOutOfTheTraits() throws Exception {
		UUID minecraftProjectId = ProjectFixtures.createProject(owner, orgId, "minecraft", "minecraft", null, "minecraft");
		registerServer(minecraftProjectId, SERVER_UUID);
		ingest(minecraftProjectId, playerTrait(PLAYER_UUID, now.minus(1, ChronoUnit.HOURS)));

		JsonNode traits = profile(minecraftProjectId, "player", PLAYER_UUID).get("traits");
		assertThat(traits.propertyNames()).containsExactlyInAnyOrder("player_uuid", "player_name", "rank");
		assertThat(traits.get("rank").asString()).isEqualTo("vip");
	}

	@Test
	void theActivityIsReadFromTheActorsSessionsAndAbsentWithoutThem() throws Exception {
		UUID minecraftProjectId = ProjectFixtures.createProject(owner, orgId, "activity", "activity", null, "minecraft");
		UUID otherProjectId = ProjectFixtures.createProject(owner, orgId, "other-activity", "other-activity", null, "minecraft");
		registerServer(minecraftProjectId, SERVER_UUID);
		ingest(minecraftProjectId, playerTrait(PLAYER_UUID, now.minus(1, ChronoUnit.HOURS)),
			playerTrait(QUIET_UUID, now.minus(1, ChronoUnit.HOURS)));
		assertThat(profile(minecraftProjectId, "player", PLAYER_UUID).get("activity").get("status").asString())
			.isEqualTo("building");

		Instant backendStart = now.minus(5, ChronoUnit.HOURS);
		Instant networkStart = now.minus(2, ChronoUnit.HOURS);
		visitWithTwentyActiveMinutes(minecraftProjectId, PLAYER_UUID, backendStart);
		connect(minecraftProjectId, "network", PLAYER_UUID, networkStart, networkStart.plus(1, ChronoUnit.HOURS));
		connect(otherProjectId, "player", PLAYER_UUID, now.minus(3, ChronoUnit.HOURS), now.minus(2, ChronoUnit.HOURS));
		TestActorEngine engine = new TestActorEngine(context, now);
		engine.publish(minecraftProjectId);
		engine.publish(otherProjectId);

		JsonNode activity = profile(minecraftProjectId, "player", PLAYER_UUID).get("activity");
		assertThat(activity.get("status").asString()).isEqualTo("ok");
		assertThat(activity.get("sessions").asLong()).isEqualTo(2L);
		assertThat(activity.get("connected_ms").asLong()).isEqualTo(2 * ONE_HOUR_MILLIS);
		assertThat(activity.get("active_ms").asLong()).isEqualTo(TWENTY_MINUTES_MILLIS);
		assertThat(Instant.parse(activity.get("first_seen").asString()))
			.isCloseTo(backendStart, within(1, ChronoUnit.SECONDS));
		assertThat(Instant.parse(activity.get("last_seen").asString()))
			.isCloseTo(networkStart.plus(1, ChronoUnit.HOURS), within(1, ChronoUnit.SECONDS));

		assertThat(profile(minecraftProjectId, "player", QUIET_UUID).get("activity")).isNull();
		JsonNode elsewhere = profile(otherProjectId, "player", PLAYER_UUID);
		assertThat(elsewhere.get("activity").get("sessions").asLong()).isEqualTo(1L);
		assertThat(elsewhere.get("traits").isEmpty()).as("an actor that never sent traits").isTrue();
		assertProblem(profileReply(otherProjectId, "player", QUIET_UUID), 404, "actor_profile_not_found");
	}

	@Test
	void regressionPlayerHistoryDropsDuplicateProxyVisitsButKeepsSwitches() throws Exception {
		UUID project = ProjectFixtures.createProject(owner, orgId, "switches", "switches", null, "minecraft");
		Instant start = now.minus(2, ChronoUnit.HOURS);
		Instant transfer = start.plusSeconds(600);
		Instant end = transfer.plusSeconds(300);
		connect(project, "player", PLAYER_UUID, start, transfer.plusMillis(100));
		event(project, "network.join", PLAYER_UUID, start.plusMillis(200), "{\"to_server\":\"lobby\"}");
		heartbeats(project, "network", PLAYER_UUID, start, transfer, "{}");
		event(project, "network.switch", PLAYER_UUID, transfer, "{\"from_server\":\"lobby\",\"to_server\":\"survival\"}");
		heartbeats(project, "network", PLAYER_UUID, transfer, end, "{}");
		event(project, "network.quit", PLAYER_UUID, end, "{}");
		new TestActorEngine(context, now).publish(project);

		JsonNode visits = owner.client().get("/api/v1/projects/" + project + "/actors/players/" + PLAYER_UUID
			+ "/activity?from=" + start + "&to=" + end).body().get("visits");
		assertThat(visits).hasSize(2);
		assertThat(visits.get(0).get("server").asString()).isEqualTo("unknown-server");
		assertThat(visits.get(0).get("connected_ms").asLong()).isEqualTo(300_000);
		assertThat(visits.get(1).get("server").asString()).isEqualTo(SERVER_UUID);
	}

	@Test
	void playerHistoryClipsBothEndsAndKeepsServerVisitsOutOfNetworkHours() throws Exception {
		UUID project = ProjectFixtures.createProject(owner, orgId, "history", "history", null, "minecraft");
		Instant boundary = now.truncatedTo(ChronoUnit.HOURS).minus(2, ChronoUnit.HOURS);
		insertHistorySessions(project, boundary);
		Reply reply = owner.client().get("/api/v1/projects/" + project + "/actors/players/" + PLAYER_UUID
			+ "/activity?from=" + boundary.minusSeconds(600) + "&to=" + boundary.plusSeconds(600));
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		JsonNode history = reply.body();
		assertThat(history.get("sessions").size()).isEqualTo(1);
		assertThat(history.get("sessions").get(0).get("connected_ms").asLong()).isEqualTo(TWENTY_MINUTES_MILLIS);
		assertThat(history.get("visits").get(0).get("server").asString()).isEqualTo(SERVER_UUID);
		assertThat(history.get("hours").get(0).get("connected_ms").asLong()).isEqualTo(600_000);
		assertThat(history.get("hours").get(1).get("active_ms").asLong()).isEqualTo(60_000);
	}

	@Test
	void playerHistoryStatisticsAndEventsAreReadFromTheWindow() throws Exception {
		UUID project = ProjectFixtures.createProject(owner, orgId, "statistics", "statistics", null, "minecraft");
		Instant boundary = now.truncatedTo(ChronoUnit.HOURS).minus(2, ChronoUnit.HOURS);
		insertHistorySessions(project, boundary);
		client.execute("""
			INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, received_at, retention_days, properties)
			SELECT '%s', 'player', name, player, fromUnixTimestamp64Milli(%d), fromUnixTimestamp64Milli(%d), 30, data::JSON
			FROM values('name String, player String, data String',
				('player.heartbeat', '%s', '{"ping_ms":42}'),
				('network.join', '%s', '{"platform":"java","version":770,"player_name":"Steve"}'),
				('player.death', '%s', '{"damage_type":"minecraft:fall","world":"spawn"}'),
				('player.vote', '%s', '{"site":"test"}'))
			""".formatted(project, boundary.toEpochMilli(), boundary.toEpochMilli(), PLAYER_UUID, PLAYER_UUID,
				PLAYER_UUID, QUIET_UUID)).join();
		String window = "/activity?from=" + boundary.minusSeconds(600) + "&to=" + boundary.plusSeconds(600);
		JsonNode history = owner.client().get("/api/v1/projects/" + project + "/actors/players/" + PLAYER_UUID + window)
			.body();
		assertThat(history.get("statistics").get("ping_ms").asDouble()).isEqualTo(42);
		assertThat(history.get("statistics").get("cause").asString()).isEqualTo("minecraft:fall");
		assertThat(history.get("statistics").get("votes").asLong()).isZero();
		assertThat(history.get("events").size()).isEqualTo(2);
		JsonNode voter = owner.client().get("/api/v1/projects/" + project + "/actors/players/" + QUIET_UUID + window)
			.body().get("statistics");
		assertThat(voter.get("vote_days").get(0).asString()).isEqualTo(boundary.atZone(ZoneOffset.UTC).toLocalDate().toString());
		assertThat(voter.get("ping_ms")).isNull();
	}

	@Test
	void thePlaytimeRankingOrdersByConnectedTimeLimitsAndNarrowsToAServer() throws Exception {
		UUID minecraftProjectId = ProjectFixtures.createProject(owner, orgId, "ranking", "ranking", null, "minecraft");
		UUID otherProjectId = ProjectFixtures.createProject(owner, orgId, "other-ranking", "other-ranking", null, "minecraft");
		registerServer(minecraftProjectId, SERVER_UUID);
		ingest(minecraftProjectId, playerTrait(PLAYER_UUID, now.minus(1, ChronoUnit.HOURS)),
			playerTrait(QUIET_UUID, now.minus(1, ChronoUnit.HOURS)));
		visitWithTwentyActiveMinutes(minecraftProjectId, PLAYER_UUID, now.minus(5, ChronoUnit.HOURS));
		connect(minecraftProjectId, "network", PLAYER_UUID, now.minus(2, ChronoUnit.HOURS), now.minus(1, ChronoUnit.HOURS));
		connect(minecraftProjectId, "network", NETWORK_ONLY_UUID, now.minus(4, ChronoUnit.HOURS),
			now.minus(1, ChronoUnit.HOURS));
		connect(otherProjectId, "player", PLAYER_UUID, now.minus(5, ChronoUnit.HOURS), now.minus(10, ChronoUnit.MINUTES));
		TestActorEngine engine = new TestActorEngine(context, now);
		engine.publish(minecraftProjectId);
		engine.publish(otherProjectId);

		JsonNode ranking = ranking(minecraftProjectId, "");
		assertThat(ranking.get("status").asString()).isEqualTo("ok");
		assertThat(ranking.get("rows").size()).isEqualTo(2);
		JsonNode first = ranking.get("rows").get(0);
		assertThat(first.get("actor_id").asString()).isEqualTo(NETWORK_ONLY_UUID);
		assertThat(first.get("connected_ms").asLong()).isEqualTo(3 * ONE_HOUR_MILLIS);
		assertThat(first.get("active_ms")).isNull();
		assertThat(first.get("name")).isNull();
		JsonNode second = ranking.get("rows").get(1);
		assertThat(second.get("actor_id").asString()).isEqualTo(PLAYER_UUID);
		assertThat(second.get("sessions").asLong()).isEqualTo(2L);
		assertThat(second.get("connected_ms").asLong()).isEqualTo(2 * ONE_HOUR_MILLIS);
		assertThat(second.get("active_ms").asLong()).isEqualTo(TWENTY_MINUTES_MILLIS);
		assertThat(second.get("name").asString()).isEqualTo("Steve");

		assertThat(ranking(minecraftProjectId, "&limit=1").get("rows").get(0).get("actor_id").asString())
			.isEqualTo(NETWORK_ONLY_UUID);
		assertProblem(rankingReply(minecraftProjectId, "&limit=51"), 400, "invalid_query");

		JsonNode scoped = ranking(minecraftProjectId, "&server_scope=" + SERVER_UUID);
		assertThat(scoped.get("rows").size()).isEqualTo(1);
		assertThat(scoped.get("rows").get(0).get("actor_id").asString()).isEqualTo(PLAYER_UUID);
		assertThat(scoped.get("rows").get(0).get("connected_ms").asLong()).isEqualTo(ONE_HOUR_MILLIS);
	}

	@Test
	void theRetentionRankingOrdersGroupsLimitsAndRejectsABadLimit() throws Exception {
		UUID minecraftProjectId = ProjectFixtures.createProject(owner, orgId, "retention-ranking", "retention-ranking", null, "minecraft");
		LocalDate cohortDay = LocalDate.ofInstant(now, ZoneOffset.UTC).minusDays(20);
		seedCountryEntrants(minecraftProjectId, "FR", 20, 12, cohortDay);
		seedCountryEntrants(minecraftProjectId, "DE", 20, 10, cohortDay);
		seedCountryEntrants(minecraftProjectId, "US", 3, 3, cohortDay);
		event(minecraftProjectId, "network.join", "unknown-actor", noon(cohortDay), "{}");
		new TestActorEngine(context, now).publish(minecraftProjectId);

		Reply reply = retentionRankingReply(minecraftProjectId, cohortDay, "");
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		JsonNode ranking = reply.body();
		assertThat(ranking.get("status").asString()).isEqualTo("ok");
		JsonNode rows = ranking.get("rows");
		assertThat(rows.size()).isEqualTo(4);
		assertThat(rows.get(0).get("group").asString()).isEqualTo("FR");
		assertThat(rows.get(0).get("status").asString()).isEqualTo("ranked");
		assertThat(rows.get(0).get("rank").asInt()).isEqualTo(1);
		assertThat(rows.get(0).get("cohort_size").asLong()).isEqualTo(20);
		assertThat(rows.get(0).get("retention").asDouble()).isCloseTo(0.6, within(1e-9));
		assertThat(rows.get(1).get("group").asString()).isEqualTo("DE");
		assertThat(rows.get(1).get("rank").asInt()).isEqualTo(2);
		assertThat(rows.get(1).get("retention").asDouble()).isCloseTo(0.5, within(1e-9));
		assertThat(rows.get(2).get("group").asString()).isEqualTo("US");
		assertThat(rows.get(2).get("status").asString()).isEqualTo("too_few");
		assertThat(rows.get(2).get("rank")).isNull();
		assertThat(rows.get(3).get("group").asString()).isEqualTo("unknown");
		assertThat(rows.get(3).get("status").asString()).isEqualTo("missing");
		assertThat(rows.get(3).get("rank")).isNull();

		Reply limited = retentionRankingReply(minecraftProjectId, cohortDay, "&limit=2");
		assertThat(limited.status()).as(String.valueOf(limited.body())).isEqualTo(200);
		assertThat(limited.body().get("rows")).hasSize(2);
		assertThat(limited.body().get("rows").get(1).get("group").asString()).isEqualTo("DE");
		assertProblem(retentionRankingReply(minecraftProjectId, cohortDay, "&limit=51"), 400, "invalid_query");
	}

	private JsonNode ranking(UUID targetProjectId, String extraQuery) throws Exception {
		Reply reply = rankingReply(targetProjectId, extraQuery);
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		return reply.body();
	}

	private Reply rankingReply(UUID targetProjectId, String extraQuery) throws Exception {
		String range = "kind=player&from=" + now.minus(6, ChronoUnit.HOURS) + "&to=" + now;
		return owner.client().get("/api/v1/projects/" + targetProjectId + "/actors/playtime-ranking?" + range + extraQuery);
	}

	private Reply retentionRankingReply(UUID targetProjectId, LocalDate cohortDay, String extraQuery) throws Exception {
		String range = "kind=player&acquisition_dimension=country&from=" + cohortDay + "T00:00:00Z&to="
			+ cohortDay.plusDays(1) + "T00:00:00Z";
		return owner.client().get("/api/v1/projects/" + targetProjectId + "/actors/retention-ranking?" + range
			+ extraQuery);
	}

	private void seedCountryEntrants(UUID project, String country, int entrants, int returned, LocalDate cohortDay) {
		for (int index = 0; index < entrants; index++) {
			String actorId = country + "-" + index;
			event(project, "network.join", actorId, noon(cohortDay), "{\"country\":\"" + country + "\"}");
			if (index < returned) {
				event(project, "network.join", actorId, noon(cohortDay.plusDays(7)), "{}");
			}
		}
	}

	private static Instant noon(LocalDate day) {
		return day.atTime(12, 0).toInstant(ZoneOffset.UTC);
	}

	private void registerServer(UUID minecraftProjectId, String serverId) throws Exception {
		String serverKey = ProjectFixtures.apiKey(jdbcTemplate, minecraftProjectId, null, "SECRET", false,
			new String[0]).key();
		Reply registered = ProjectFixtures.registerServer(port, serverKey, serverId);
		assertThat(registered.status()).as(String.valueOf(registered.body())).isEqualTo(200);
	}

	private static String playerTrait(String playerId, Instant timestamp) {
		return "{\"event_name\":\"prism.actor_traits\",\"timestamp\":\"" + timestamp
			+ "\",\"actor_kind\":\"player\",\"actor_id\":\"" + playerId + "\",\"properties\":{\"layer\":\"backend\","
			+ "\"trait_revision\":\"" + OLDER_REVISION + "\",\"player_uuid\":\"" + playerId
			+ "\",\"player_name\":\"Steve\",\"server\":\"" + SERVER_UUID + "\",\"rank\":\"vip\"}}";
	}

	private void insertHistorySessions(UUID project, Instant boundary) {
		for (String playerId : List.of(PLAYER_UUID, QUIET_UUID)) {
			visit(project, playerId, boundary.minusSeconds(3600), boundary.plusSeconds(3600), boundary.minusSeconds(3600),
				boundary.plusSeconds(60));
		}
		new TestActorEngine(context, now).publish(project);
	}

	private void visitWithTwentyActiveMinutes(UUID project, String playerId, Instant start) {
		visit(project, playerId, start, start.plus(1, ChronoUnit.HOURS), start.plus(30, ChronoUnit.MINUTES),
			start.plus(50, ChronoUnit.MINUTES));
	}

	/**
	 * Stores a visit to the test's server whose player was active only during a part of it.
	 */
	private void visit(UUID project, String playerId, Instant start, Instant end, Instant activeFrom, Instant activeUntil) {
		event(project, "player.join", playerId, start, ON_SERVER);
		heartbeats(project, "player", playerId, start, activeFrom, ON_SERVER);
		heartbeats(project, "player", playerId, activeFrom, activeUntil,
			"{\"server\":\"" + SERVER_UUID + "\",\"active_ms\":60000,\"window_ms\":60000}");
		heartbeats(project, "player", playerId, activeUntil, end, ON_SERVER);
		event(project, "player.quit", playerId, end, ON_SERVER);
	}

	/**
	 * Stores a connection without activity, to the test's server when the server itself reports it.
	 *
	 * @param project the project
	 * @param reporter the prefix of the event names, {@code player} for a server or {@code network} for a proxy
	 * @param playerId the player
	 * @param start when the player joined
	 * @param end when the player quit
	 */
	private void connect(UUID project, String reporter, String playerId, Instant start, Instant end) {
		String properties = reporter.equals("player") ? ON_SERVER : "{}";
		event(project, reporter + ".join", playerId, start, properties);
		heartbeats(project, reporter, playerId, start, end, properties);
		event(project, reporter + ".quit", playerId, end, properties);
	}

	/**
	 * Stores a heartbeat for every full minute after {@code from}, up to and including {@code until}.
	 */
	private void heartbeats(UUID project, String reporter, String playerId, Instant from, Instant until, String properties) {
		List<EventRow> rows = new ArrayList<>();
		for (Instant at = from.plusSeconds(60); !at.isAfter(until); at = at.plusSeconds(60)) {
			rows.add(new EventRow(playerId, at.toEpochMilli(), at.toEpochMilli(), properties));
		}
		if (!rows.isEmpty()) {
			ActorFixtures.insertEvents(client, project, "player", reporter + ".heartbeat", rows);
		}
	}

	private void event(UUID project, String eventName, String playerId, Instant at, String properties) {
		ActorFixtures.insertEvent(client, project, "player", eventName, playerId, at.toEpochMilli(), at.toEpochMilli(),
			properties);
	}

	private void ingest(UUID targetProjectId, String... events) throws Exception {
		EventFixtures.ingest(port, jdbcTemplate, targetProjectId, events);
	}

	private JsonNode profile(UUID targetProjectId, String kind, String id) throws Exception {
		Reply reply = profileReply(targetProjectId, kind, id);
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		return reply.body();
	}

	private Reply profileReply(UUID targetProjectId, String kind, String id) throws Exception {
		return owner.client().get("/api/v1/projects/" + targetProjectId + "/actors/profile?kind=" + kind + "&id=" + id);
	}

	/**
	 * Builds one {@code prism.actor_traits} event carrying a whole snapshot. The traits are the JSON members that
	 * follow the revision, without braces.
	 */
	private static String snapshot(String kind, String actorId, Instant timestamp, String revision, String traits) {
		return "{\"event_name\":\"prism.actor_traits\",\"timestamp\":\"" + timestamp + "\",\"actor_kind\":\"" + kind
			+ "\",\"actor_id\":\"" + actorId + "\",\"properties\":{\"trait_revision\":\"" + revision + "\"," + traits + "}}";
	}
}

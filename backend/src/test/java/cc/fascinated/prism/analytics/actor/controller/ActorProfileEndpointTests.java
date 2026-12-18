package cc.fascinated.prism.analytics.actor.controller;

import static cc.fascinated.prism.support.Problems.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import cc.fascinated.prism.analytics.actor.service.maintenance.ActorDayBackfillService;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.analytics.actor.service.session.SessionRow;
import cc.fascinated.prism.common.time.TimeRanges;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.ActorKindFixtures;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.EventFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.SessionFixtures;
import com.clickhouse.client.api.Client;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
	private static final String QUIET_UUID = "223e4567-e89b-42d3-a456-426614174000";
	private static final String NETWORK_ONLY_UUID = "323e4567-e89b-42d3-a456-426614174000";
	private static final long ONE_HOUR_MILLIS = 3_600_000L;
	private static final long TWENTY_MINUTES_MILLIS = 1_200_000L;

	@Autowired
	private ActorDayBackfillService backfill;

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
		projectId = ProjectFixtures.createProject(owner, orgId, "web");
		now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
	}

	@Test
	void theNewestSnapshotReplacesTheWholeProfile() throws Exception {
		ingest(projectId, snapshot("actor", "a1", now.minus(2, ChronoUnit.HOURS), OLDER_REVISION,
			"\"rank\":\"1\",\"plan\":\"free\",\"region\":\"eu\""));
		ingest(projectId, snapshot("actor", "a1", now.minus(1, ChronoUnit.HOURS), NEWER_REVISION,
			"\"rank\":\"2\",\"region\":\"us\""));

		JsonNode current = profile(projectId, "actor", "a1", null);
		assertThat(Instant.parse(current.get("observed_at").asString()))
			.isCloseTo(now.minus(1, ChronoUnit.HOURS), within(1, ChronoUnit.SECONDS));
		assertThat(current.get("traits").propertyNames()).containsExactlyInAnyOrder("rank", "region");
		assertThat(current.get("traits").get("rank").asString()).isEqualTo("2");

		JsonNode earlier = profile(projectId, "actor", "a1", now.minus(90, ChronoUnit.MINUTES).toString());
		assertThat(Instant.parse(earlier.get("observed_at").asString()))
			.isCloseTo(now.minus(2, ChronoUnit.HOURS), within(1, ChronoUnit.SECONDS));
		assertThat(earlier.get("traits").propertyNames()).containsExactlyInAnyOrder("rank", "plan", "region");
		assertThat(earlier.get("traits").get("plan").asString()).isEqualTo("free");

		assertProblem(profileReply(projectId, "actor", "a1", now.minus(3, ChronoUnit.HOURS).toString()), 404,
			"actor_profile_not_found");
	}

	@Test
	void theNewerRevisionWinsATieInEventTime() throws Exception {
		Instant sameTime = now.minus(1, ChronoUnit.HOURS);
		ingest(projectId, snapshot("actor", "a1", sameTime, NEWER_REVISION, "\"rank\":\"2\""),
			snapshot("actor", "a1", sameTime, OLDER_REVISION, "\"rank\":\"1\""));

		assertThat(profile(projectId, "actor", "a1", null).get("traits").get("rank").asString()).isEqualTo("2");
	}

	@Test
	void aTieInEventTimeAndRevisionIsDecidedTheSameWayWhateverTheInsertOrder() throws Exception {
		UUID otherProjectId = ProjectFixtures.createProject(owner, orgId, "web-ordered");
		Instant sameTime = now.minus(1, ChronoUnit.HOURS);
		String first = snapshot("actor", "a1", sameTime, NEWER_REVISION, "\"rank\":\"1\",\"plan\":\"free\"");
		String second = snapshot("actor", "a1", sameTime, NEWER_REVISION, "\"rank\":\"2\"");
		ingest(projectId, first, second);
		ingest(otherProjectId, second, first);

		JsonNode traits = profile(projectId, "actor", "a1", null).get("traits");
		assertThat(traits).isEqualTo(profile(otherProjectId, "actor", "a1", null).get("traits"));
	}

	@Test
	void expiredAndFutureSnapshotsAreIgnored() throws Exception {
		UUID shortRetentionProjectId = ProjectFixtures.createProject(owner, orgId, "web-short", "web-short", 1);
		ingest(shortRetentionProjectId, snapshot("actor", "a1", now.minus(2, ChronoUnit.DAYS), OLDER_REVISION,
			"\"rank\":\"1\""));
		assertProblem(profileReply(shortRetentionProjectId, "actor", "a1", null), 404, "actor_profile_not_found");

		ingest(shortRetentionProjectId, snapshot("actor", "a1", now.plus(30, ChronoUnit.MINUTES), NEWER_REVISION,
			"\"rank\":\"9\""));
		assertProblem(profileReply(shortRetentionProjectId, "actor", "a1", null), 404, "actor_profile_not_found");

		ingest(shortRetentionProjectId, snapshot("actor", "a1", now.minus(1, ChronoUnit.HOURS), OLDER_REVISION,
			"\"rank\":\"2\""));
		JsonNode profile = profile(shortRetentionProjectId, "actor", "a1", null);
		assertThat(profile.get("traits").get("rank").asString()).isEqualTo("2");
	}

	@Test
	void theKindAndTheProjectAreIsolated() throws Exception {
		enableVisitorKind();
		ingest(projectId, snapshot("actor", "a1", now.minus(1, ChronoUnit.HOURS), OLDER_REVISION, "\"rank\":\"1\""));
		ingest(projectId, snapshot("visitor", "a1", now.minus(1, ChronoUnit.HOURS), OLDER_REVISION,
			"\"visitor_id\":\"a1\",\"rank\":\"vip\""));
		UUID otherProjectId = ProjectFixtures.createProject(owner, orgId, "web-other");
		ingest(otherProjectId, snapshot("actor", "a1", now.minus(1, ChronoUnit.HOURS), NEWER_REVISION, "\"rank\":\"9\""));

		assertThat(profile(projectId, "actor", "a1", null).get("traits").get("rank").asString()).isEqualTo("1");
		assertThat(profile(projectId, "visitor", "a1", null).get("traits").get("rank").asString()).isEqualTo("vip");
		assertThat(profile(otherProjectId, "actor", "a1", null).get("traits").get("rank").asString()).isEqualTo("9");
		assertProblem(profileReply(projectId, "actor", "b2", null), 404, "actor_profile_not_found");
	}

	@Test
	void thePartitionKeyAndRevisionAreLeftOutOfTheTraits() throws Exception {
		UUID minecraftProjectId = createMinecraftProject("minecraft");
		registerServer(minecraftProjectId, SERVER_UUID);
		ingest(minecraftProjectId, playerTrait(PLAYER_UUID, now.minus(1, ChronoUnit.HOURS)));

		JsonNode traits = profile(minecraftProjectId, "player", PLAYER_UUID, null).get("traits");
		assertThat(traits.propertyNames()).containsExactlyInAnyOrder("player_uuid", "player_name", "rank");
		assertThat(traits.get("rank").asString()).isEqualTo("vip");
	}

	@Test
	void theActivityIsReadFromTheActorsSessionsAndAbsentWithoutThem() throws Exception {
		UUID minecraftProjectId = createMinecraftProject("activity");
		UUID otherProjectId = createMinecraftProject("other-activity");
		registerServer(minecraftProjectId, SERVER_UUID);
		ingest(minecraftProjectId, playerTrait(PLAYER_UUID, now.minus(1, ChronoUnit.HOURS)),
			playerTrait(QUIET_UUID, now.minus(1, ChronoUnit.HOURS)));
		assertThat(profile(minecraftProjectId, "player", PLAYER_UUID, null).get("activity").get("status").asString())
			.isEqualTo("building");

		buildActivityCoverage(minecraftProjectId);
		Instant backendStart = now.minus(5, ChronoUnit.HOURS);
		Instant networkStart = now.minus(2, ChronoUnit.HOURS);
		List<Range> backendActive = List.of(new Range(backendStart.plus(30, ChronoUnit.MINUTES).toEpochMilli(),
			backendStart.plus(50, ChronoUnit.MINUTES).toEpochMilli()));
		SessionFixtures.insertStoredSessions(client, List.of(
			session(minecraftProjectId, PLAYER_UUID, "backend", Scope.ACTOR, "", backendStart,
				backendStart.plus(1, ChronoUnit.HOURS), backendActive),
			session(minecraftProjectId, PLAYER_UUID, "network", Scope.ACTOR, "", networkStart,
				networkStart.plus(1, ChronoUnit.HOURS), List.of()),
			session(minecraftProjectId, PLAYER_UUID, "backend", Scope.PARTITION, SERVER_UUID, backendStart,
				backendStart.plus(1, ChronoUnit.HOURS), backendActive),
			session(otherProjectId, PLAYER_UUID, "backend", Scope.ACTOR, "", now.minus(3, ChronoUnit.HOURS),
				now.minus(2, ChronoUnit.HOURS), List.of())));

		JsonNode activity = profile(minecraftProjectId, "player", PLAYER_UUID, null).get("activity");
		assertThat(activity.get("status").asString()).isEqualTo("ok");
		assertThat(activity.get("sessions").asLong()).isEqualTo(2L);
		assertThat(activity.get("connected_ms").asLong()).isEqualTo(2 * ONE_HOUR_MILLIS);
		assertThat(activity.get("active_ms").asLong()).isEqualTo(TWENTY_MINUTES_MILLIS);
		assertThat(Instant.parse(activity.get("first_seen").asString()))
			.isCloseTo(backendStart, within(1, ChronoUnit.SECONDS));
		assertThat(Instant.parse(activity.get("last_seen").asString()))
			.isCloseTo(networkStart.plus(1, ChronoUnit.HOURS), within(1, ChronoUnit.SECONDS));

		assertThat(profile(minecraftProjectId, "player", QUIET_UUID, null).get("activity")).isNull();
		assertProblem(profileReply(otherProjectId, "player", PLAYER_UUID, null), 404, "actor_profile_not_found");
	}

	@Test
	void regressionAHistoricalProfileLeavesOutLaterSessionsAndCutsOneCrossingTheInstant() throws Exception {
		UUID minecraftProjectId = createMinecraftProject("historical-activity");
		registerServer(minecraftProjectId, SERVER_UUID);
		ingest(minecraftProjectId, playerTrait(PLAYER_UUID, now.minus(1, ChronoUnit.HOURS)));
		buildActivityCoverage(minecraftProjectId);
		Instant at = now.minus(30, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);
		SessionFixtures.insertStoredSessions(client, List.of(
			session(minecraftProjectId, PLAYER_UUID, "network", Scope.ACTOR, "", now.minus(3, ChronoUnit.HOURS),
				now.minus(2, ChronoUnit.HOURS), List.of()),
			session(minecraftProjectId, PLAYER_UUID, "network", Scope.ACTOR, "", now.minus(100, ChronoUnit.MINUTES),
				now.minus(20, ChronoUnit.MINUTES), List.of()),
			session(minecraftProjectId, PLAYER_UUID, "network", Scope.ACTOR, "", now.minus(15, ChronoUnit.MINUTES),
				now.minus(10, ChronoUnit.MINUTES), List.of())));

		JsonNode activity = profile(minecraftProjectId, "player", PLAYER_UUID, at.toString()).get("activity");

		assertThat(activity.get("sessions").asLong()).isEqualTo(2L);
		assertThat(activity.get("connected_ms").asLong()).isEqualTo(ONE_HOUR_MILLIS + 70 * 60_000L);
		assertThat(Instant.parse(activity.get("last_seen").asString())).isEqualTo(at);
	}

	@Test
	void thePlaytimeRankingOrdersByConnectedTimeLimitsAndNarrowsToAServer() throws Exception {
		UUID minecraftProjectId = createMinecraftProject("ranking");
		UUID otherProjectId = createMinecraftProject("other-ranking");
		registerServer(minecraftProjectId, SERVER_UUID);
		ingest(minecraftProjectId, playerTrait(PLAYER_UUID, now.minus(1, ChronoUnit.HOURS)),
			playerTrait(QUIET_UUID, now.minus(1, ChronoUnit.HOURS)));
		buildActivityCoverage(minecraftProjectId);
		Instant backendStart = now.minus(5, ChronoUnit.HOURS);
		Instant networkStart = now.minus(2, ChronoUnit.HOURS);
		List<Range> backendActive = List.of(new Range(backendStart.plus(30, ChronoUnit.MINUTES).toEpochMilli(),
			backendStart.plus(50, ChronoUnit.MINUTES).toEpochMilli()));
		SessionFixtures.insertStoredSessions(client, List.of(
			session(minecraftProjectId, PLAYER_UUID, "backend", Scope.ACTOR, "", backendStart,
				backendStart.plus(1, ChronoUnit.HOURS), backendActive),
			session(minecraftProjectId, PLAYER_UUID, "network", Scope.ACTOR, "", networkStart,
				networkStart.plus(1, ChronoUnit.HOURS), List.of()),
			session(minecraftProjectId, PLAYER_UUID, "backend", Scope.PARTITION, SERVER_UUID, backendStart,
				backendStart.plus(1, ChronoUnit.HOURS), backendActive),
			session(minecraftProjectId, NETWORK_ONLY_UUID, "network", Scope.ACTOR, "", now.minus(4, ChronoUnit.HOURS),
				now.minus(1, ChronoUnit.HOURS), List.of()),
			session(otherProjectId, PLAYER_UUID, "backend", Scope.ACTOR, "", now.minus(5, ChronoUnit.HOURS),
				now.minus(10, ChronoUnit.MINUTES), backendActive)));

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

	private JsonNode ranking(UUID targetProjectId, String extraQuery) throws Exception {
		Reply reply = rankingReply(targetProjectId, extraQuery);
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		return reply.body();
	}

	private Reply rankingReply(UUID targetProjectId, String extraQuery) throws Exception {
		String range = "kind=player&from=" + now.minus(6, ChronoUnit.HOURS) + "&to=" + now;
		return owner.client().get("/api/v1/projects/" + targetProjectId + "/actors/playtime-ranking?" + range + extraQuery);
	}

	private UUID createMinecraftProject(String slug) throws Exception {
		Reply created = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"" + slug + "\",\"slug\":\"" + slug + "\",\"type\":\"minecraft\"}");
		assertThat(created.status()).isEqualTo(201);
		return UUID.fromString(created.body().get("id").asString());
	}

	private void registerServer(UUID minecraftProjectId, String serverId) throws Exception {
		String serverKey = ProjectFixtures.apiKey(jdbcTemplate, minecraftProjectId, null, "SECRET", false,
			new String[0]).key();
		Reply registered = new BrowserClient(port).withHeader("Authorization", "Bearer " + serverKey)
			.put("/api/v1/servers/" + serverId + "/registration",
				"{\"name\":\"lobby\",\"software\":\"paper\",\"plugin_version\":\"1.0.0\",\"game_version\":\"1.21.4\"}");
		assertThat(registered.status()).as(String.valueOf(registered.body())).isEqualTo(200);
	}

	private static String playerTrait(String playerId, Instant timestamp) {
		return "{\"event_name\":\"prism.actor_traits\",\"timestamp\":\"" + timestamp
			+ "\",\"actor_kind\":\"player\",\"actor_id\":\"" + playerId + "\",\"properties\":{\"layer\":\"backend\","
			+ "\"trait_revision\":\"" + OLDER_REVISION + "\",\"player_uuid\":\"" + playerId
			+ "\",\"player_name\":\"Steve\",\"server\":\"" + SERVER_UUID + "\",\"rank\":\"vip\"}}";
	}

	/**
	 * Marks the player kind's snapshot complete at the current time with its retained history backfilled, so the activity
	 * can be read.
	 *
	 * @param minecraftProjectId the project whose player kind is built
	 */
	private void buildActivityCoverage(UUID minecraftProjectId) {
		int retentionDays = jdbcTemplate.queryForObject("SELECT retention_days FROM projects WHERE id = ?", Integer.class,
			minecraftProjectId);
		Timestamp watermark = Timestamp.from(now);
		jdbcTemplate.update("UPDATE actor_kinds SET published_revision = 1, history_from = ?, receipt_until = ?, built_at = ? "
			+ "WHERE project_id = ? AND kind = 'player'", Timestamp.from(now.minus(retentionDays, ChronoUnit.DAYS)),
			watermark, watermark, minecraftProjectId);
		ActorKindFixtures.backfillActivityMonths(backfill, minecraftProjectId, "player", retentionDays, now);
	}

	/**
	 * Builds one stored session version of a player at revision one, connected for its whole length and closed by a quit.
	 *
	 * @param projectId   the project the session belongs to
	 * @param playerId    the player
	 * @param streamId    the stream the session came from
	 * @param scope       the scope the session counts at
	 * @param partitionKey the partition, or the empty string at actor scope
	 * @param start       the session start
	 * @param end         the session end
	 * @param activeRanges the ranges the player was active within the session
	 * @return the stored version
	 */
	private static SessionRow session(UUID projectId, String playerId, String streamId, Scope scope, String partitionKey,
		Instant start, Instant end, List<Range> activeRanges) {
		List<Range> connectedRanges = List.of(new Range(start.toEpochMilli(), end.toEpochMilli()));
		return new SessionRow(projectId, "player", playerId, streamId, scope, partitionKey, 1L, false,
			start.toEpochMilli(), end.toEpochMilli(), end.toEpochMilli(), connectedRanges, activeRanges,
			TimeRanges.totalLength(activeRanges), CloseReason.QUIT, false, false, false, Map.of(),
			SessionFixtures.RETENTION_DAYS);
	}

	private void enableVisitorKind() throws Exception {
		Reply reply = owner.client().put("/api/v1/projects/" + projectId + "/actor-kinds/visitor",
			"{\"expectedRevision\":0,\"preset\":\"web\"}");
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
	}

	private void ingest(UUID targetProjectId, String... events) throws Exception {
		EventFixtures.ingest(port, jdbcTemplate, targetProjectId, events);
	}

	private JsonNode profile(UUID targetProjectId, String kind, String id, String at) throws Exception {
		Reply reply = profileReply(targetProjectId, kind, id, at);
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		return reply.body();
	}

	private Reply profileReply(UUID targetProjectId, String kind, String id, String at) throws Exception {
		String query = "kind=" + kind + "&id=" + id + (at == null ? "" : "&at=" + at);
		return owner.client().get("/api/v1/projects/" + targetProjectId + "/actors/profile?" + query);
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

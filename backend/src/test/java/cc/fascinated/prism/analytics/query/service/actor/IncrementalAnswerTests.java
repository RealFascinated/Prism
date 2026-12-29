package cc.fascinated.prism.analytics.query.service.actor;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.engine.ActorPins;
import cc.fascinated.prism.analytics.actor.engine.KindHead;
import cc.fascinated.prism.analytics.actor.engine.KindHeads;
import cc.fascinated.prism.analytics.actor.model.ActorRules.ActivityWindow;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Identity;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Stream;
import cc.fascinated.prism.analytics.actor.model.ActorRules.StreamKeys;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.query.compiler.shared.window.QueryWindows;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.actor.PresenceResult;
import cc.fascinated.prism.analytics.query.dto.retention.CohortMatrix;
import cc.fascinated.prism.analytics.query.dto.retention.CohortMatrixCell;
import cc.fascinated.prism.analytics.query.dto.retention.CohortMatrixRow;
import cc.fascinated.prism.support.ActorFixtures.GroupEvent;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.ActorKindFixtures;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Feeds random event histories to the engine group by group and compares every answer with that of a second project, which
 * is built from scratch out of the same events at the same instant. The histories hold late, early, repeated and missing
 * events, several reporters of one stream, silences right at the grace, idle and inactivity limits, and two midnights. The
 * engine dies or fails at some of its commits and has to go on from what is stored.
 */
class IncrementalAnswerTests extends ActorAnswerTestBase {

	private static final long SECOND = 1000L;
	private static final Instant EPOCH = Instant.parse("2026-12-04T00:00:00Z");
	private static final String WINDOW = ",\"from\":\"2026-12-04T00:00:00Z\",\"to\":\"2026-12-09T00:00:00Z\"";
	private static final String DAYS = "\"interval\":\"1d\"," + metrics("dau", "wau", "new_actors", "returning_actors");
	private static final String COHORTS = "\"interval\":\"1d\",\"horizon_days\":[1],";
	private static final Instant BASE = Instant.parse("2026-12-05T21:30:00Z");
	private static final int ACTORS = 150;
	private static final int EVENTS_PER_ACTOR = 40;
	private static final int GROUPS = 60;
	private static final int GROUPS_PER_COMPARISON = 20;
	private static final int RETENTION_DAYS = 30;
	private static final UUID LOBBY = UUID.fromString("01930000-0000-7000-8000-000000000001");
	private static final UUID SURVIVAL = UUID.fromString("01930000-0000-7000-8000-000000000002");
	private static final UUID PROXY = UUID.fromString("01930000-0000-7000-8000-000000000003");
	private static final List<String> REPORTERS = List.of(LOBBY.toString(), SURVIVAL.toString(), PROXY.toString());
	private static final long[] GAPS = {0, 1, 900, 5_000, 30_000, 30_000, 30_000, 59_999, 60_000, 60_001, 149_999, 150_000,
		299_999, 300_000, 300_001, 900_000};
	private static final long[] DELAYS = {0, 0, 0, 0, 0, 0, 2_000, 2_000, 40_000, 600_000, 3_600_000, -300_000};
	private static final int SILENCE_ODDS = 25;
	private static final long LONG_SILENCE = 12 * 3_600_000L;

	@Autowired
	private QueryWindows queryWindows;

	private enum History {
		PARTITIONED_LIFECYCLE,
		MINECRAFT,
		INACTIVITY
	}

	/**
	 * Lets the oldest days expire while events come in, which takes them out of what is counted, and compares the counts
	 * with the stored actors.
	 */
	@Test
	void countsAreThoseOfTheStoredActorsWhileDaysExpire() {
		ActorRules rules = rulesOf(History.MINECRAFT);
		List<GroupEvent> events = new ArrayList<>();
		Random random = new Random(7);
		for (int actor = 0; actor < ACTORS; actor++) {
			events.addAll(randomHistory(random, History.MINECRAFT, "actor-" + actor));
		}
		events.sort(Comparator.comparingLong(GroupEvent::receivedMs));
		UUID project = projectWith(rules, History.MINECRAFT);
		jdbcTemplate.update("UPDATE projects SET retention_days = 1 WHERE id = ?", project);
		engine().setTime(BASE);
		publish(project);
		LocalDate firstFloor = floorOf(project);
		for (int group = 0; group < GROUPS; group++) {
			List<GroupEvent> received = events.subList(events.size() * group / GROUPS, events.size() * (group + 1) / GROUPS);
			ActorFixtures.insertGroup(jdbcTemplate, client, project, rules.kind(), received);
			Instant now = Instant.ofEpochMilli(received.getLast().receivedMs() + 1);
			engine().passAt(now);
			if ((group + 1) % GROUPS_PER_COMPARISON == 0) {
				compareCounts(project, rules, engine().settleFrom(now));
			}
		}
		assertThat(floorOf(project)).isAfter(firstFloor);
	}

	private LocalDate floorOf(UUID project) {
		return jdbcTemplate.queryForObject("SELECT floor_day FROM actor_kinds WHERE project_id = ?", LocalDate.class, project);
	}

	@ParameterizedTest
	@EnumSource(History.class)
	void everyAnswerEqualsThatOfAFullRebuild(History history) {
		ActorRules rules = rulesOf(history);
		List<GroupEvent> events = new ArrayList<>();
		Random random = new Random(history.ordinal() + 41L);
		for (int actor = 0; actor < ACTORS; actor++) {
			events.addAll(randomHistory(random, history, (actor % 2 == 0 ? "\uFFFD" : "\uD83D\uDE00") + actor));
		}
		events.sort(Comparator.comparingLong(GroupEvent::receivedMs));
		UUID incremental = projectWith(rules, history);
		engine().setTime(BASE);
		publish(incremental);

		int deaths = 0;
		for (int group = 0; group < GROUPS; group++) {
			List<GroupEvent> received = events.subList(events.size() * group / GROUPS, events.size() * (group + 1) / GROUPS);
			ActorFixtures.insertGroup(jdbcTemplate, client, incremental, rules.kind(), received);
			Instant receivedAt = Instant.ofEpochMilli(received.getLast().receivedMs() + 1);
			engine().crashAtSomeCommits(random);
			engine().passAt(receivedAt);
			deaths = engine().stopCrashing();
			if ((group + 1) % GROUPS_PER_COMPARISON == 0) {
				Instant builtAt = engine().settleFrom(receivedAt);
				UUID rebuilt = projectWith(rules, history);
				ActorFixtures.insertGroup(jdbcTemplate, client, rebuilt, rules.kind(),
					events.subList(0, events.size() * (group + 1) / GROUPS));
				publish(rebuilt);

				Map<String, Object> expected = answers(rebuilt, rules, builtAt);
				answers(incremental, rules, builtAt).forEach((name, answer) ->
					assertThat(answer).as(name + " at " + builtAt).isEqualTo(expected.get(name)));
				compareCounts(incremental, rules, builtAt);
			}
		}
		assertThat(deaths).as("how often the engine died at a commit").isPositive();
		assertThat(engine().mostShards()).as("parts of the largest rebuild").isGreaterThan(1);
	}

	@Test
	void regressionALongBacklogIsCaughtUpInSteps() {
		ActorRules rules = rulesOf(History.MINECRAFT);
		List<GroupEvent> events = new ArrayList<>();
		Random random = new Random(11);
		for (int actor = 0; actor < ACTORS; actor++) {
			events.addAll(randomHistory(random, History.MINECRAFT, "actor-" + actor));
		}
		events.sort(Comparator.comparingLong(GroupEvent::receivedMs));
		UUID project = projectWith(rules, History.MINECRAFT);
		engine().follow(project);
		engine().setTime(insertGroups(project, rules, events, 0));
		engine().tick(); // makes the first build, which the next pass brings up to date
		engine().passAt(insertGroups(project, rules, events, 1));
		engine().passAt(insertGroups(project, rules, events, 2));
		jdbcTemplate.update("UPDATE actor_kinds SET fenced = TRUE WHERE project_id = ?", project);
		Instant received = insertGroups(project, rules, events, 3);
		engine().passAt(received);
		jdbcTemplate.update("UPDATE actor_kinds SET fenced = FALSE WHERE project_id = ?", project);
		long revision = publishedRevision(project);
		engine().tick();
		assertThat(publishedRevision(project)).isGreaterThan(revision + 2); // opening the kind takes one, a step each another
		Instant builtAt = engine().settleFrom(received);

		UUID rebuilt = projectWith(rules, History.MINECRAFT);
		ActorFixtures.insertGroup(jdbcTemplate, client, rebuilt, rules.kind(), events);
		publish(rebuilt);
		assertThat(answers(project, rules, builtAt)).isEqualTo(answers(rebuilt, rules, builtAt));
		assertThat(engine().mostGroupsRead()).isEqualTo(2);
	}

	@Test
	void regressionLateEventsOfManyActorsAreReplayedInParts() {
		ActorRules rules = rulesOf(History.MINECRAFT);
		List<GroupEvent> events = new ArrayList<>();
		Random random = new Random(12);
		for (int actor = 0; actor < ACTORS; actor++) {
			events.addAll(randomHistory(random, History.MINECRAFT, "actor-" + actor));
		}
		UUID project = projectWith(rules, History.MINECRAFT);
		Instant now = Instant.ofEpochMilli(events.stream().mapToLong(GroupEvent::receivedMs).max().getAsLong() + 1);
		engine().setTime(now);
		ActorFixtures.insertGroup(jdbcTemplate, client, project, rules.kind(),
			IntStream.range(0, events.size()).filter((index) -> index % 7 != 0).mapToObj(events::get).toList());
		publish(project);
		ActorFixtures.insertGroup(jdbcTemplate, client, project, rules.kind(),
			IntStream.range(0, events.size()).filter((index) -> index % 7 == 0).mapToObj(events::get).toList());
		engine().settleFrom(now);

		UUID rebuilt = projectWith(rules, History.MINECRAFT);
		ActorFixtures.insertGroup(jdbcTemplate, client, rebuilt, rules.kind(), events);
		publish(rebuilt);
		assertThat(answers(project, rules, now)).isEqualTo(answers(rebuilt, rules, now));
		assertThat(engine().mostEventsReplayed()).isLessThan(events.size() / 5);
	}

	private long publishedRevision(UUID project) {
		return jdbcTemplate.queryForObject("SELECT published_revision FROM actor_kinds WHERE project_id = ?", Long.class,
			project);
	}

	private Instant insertGroups(UUID project, ActorRules rules, List<GroupEvent> events, int quarter) {
		int groups = 5;
		for (int group = quarter * groups; group < (quarter + 1) * groups; group++) {
			ActorFixtures.insertGroup(jdbcTemplate, client, project, rules.kind(),
				events.subList(events.size() * group / (4 * groups), events.size() * (group + 1) / (4 * groups)));
		}
		return Instant.ofEpochMilli(events.get(events.size() * (quarter + 1) / 4 - 1).receivedMs() + 1);
	}

	@Test
	void regressionEventsOfOneInstantThatDoNotFitInMemoryAreAllReplayed() {
		ActorRules rules = rulesOf(History.INACTIVITY);
		int actors = 1500;
		List<GroupEvent> events = IntStream.range(0, 2 * actors).mapToObj((index) -> new GroupEvent("player.join",
			"actor-" + index % actors, BASE.toEpochMilli(), BASE.toEpochMilli(), "{}")).toList();
		UUID project = projectWith(rules, History.INACTIVITY);
		ActorFixtures.insertGroup(jdbcTemplate, client, project, rules.kind(), events);
		engine().setTime(BASE.plusSeconds(3600));
		publish(project);

		QueryResponse answer = ask(project, rules.kind(), List.of(), "{" + metrics("sessions", "starters") + WINDOW + "}");
		assertThat(answer.rows()).containsExactly(List.of((double) actors, (double) actors));
		assertThat(engine().mostShards()).isGreaterThan(1);
	}

	private Map<String, Object> answers(UUID project, ActorRules rules, Instant now) {
		Map<String, Object> answers = new LinkedHashMap<>();
		Map<String, String> requests = new LinkedHashMap<>();
		requests.put("days", DAYS);
		requests.put("cohorts", COHORTS + metrics("cohort_size"));
		requests.put("seen", metrics("first_seen", "last_seen"));
		requests.put("sessions", metrics("sessions", "starters", "avg_session_ms", "median_session_ms"));
		requests.put("presence", "\"interval\":\"1d\"," + metrics("connected_ms", "active_ms", "ccu", "pcu"));
		if (rules.partition() != null) {
			for (String name : List.of("days", "sessions", "presence")) {
				requests.put(name + " of a server", requests.get(name) + ",\"filters\":[{\"property\":\"server\",\"op\":\"eq\","
					+ "\"value\":\"" + SURVIVAL + "\"}]");
			}
		}
		requests.forEach((name, request) -> {
			QueryResponse answer = ask(project, rules.kind(), List.of(), "{" + request + WINDOW + "}");
			answers.put(name, Arrays.asList(answer.rows(), answer.series(), answer.coverage().estimatedSessions(),
				answer.coverage().incompleteSessions(), answer.coverage().censoredSessions()));
		});
		String presenceWindow = "\"from\":\"" + BASE.truncatedTo(ChronoUnit.HOURS) + "\",\"to\":\""
			+ BASE.plus(20, ChronoUnit.HOURS).truncatedTo(ChronoUnit.HOURS) + "\"";
		answers.put("curve", curve(project, rules, now, presenceWindow, ""));
		if (rules.partition() != null) {
			answers.put("curve by server", curve(project, rules, now, presenceWindow, ",\"group_by\":\"server\""));
		}
		answers.put("summaries", summaries(project));
		return answers;
	}

	/**
	 * Compares the answers that come from counts with ones that read every actor. A segment, a filter or a range has to be
	 * read, so each count is asked for in such a way too: for a segment everybody is in, for a matrix that is filtered by
	 * one value, or as everybody seen in a range that begins before the first event.
	 */
	private void compareCounts(UUID project, ActorRules rules, Instant now) {
		List<String> places = rules.partition() == null ? List.of("") : List.of("", ",\"server_scope\":\"" + SURVIVAL + "\"");
		List<String> dimensions = rules.acquisition().stream().map(ActorRules.Acquisition::key).toList();
		String segment = "\"segment\":\"" + segmentOfEveryActor(project) + "\",";
		for (String place : places) {
			List<String> requests = new ArrayList<>(List.of(DAYS, COHORTS + metrics("cohort_size", "retained_actors", "churn")));
			for (String dimension : dimensions) {
				String grouped = COHORTS + metrics("cohort_size", "retained_actors") + ",\"acquisition_dimension\":\"" + dimension + "\"";
				requests.add(grouped);
				requests.add(grouped + ",\"acquisition_value\":{\"present\":true,\"value\":\"one.example\"}");
				requests.add(grouped + ",\"acquisition_value\":{\"present\":false}");
			}
			for (String request : requests) {
				QueryResponse counted = ask(project, rules.kind(), List.of("survival"), "{" + request + place + WINDOW + "}");
				QueryResponse read = ask(project, rules.kind(), List.of("survival"), "{" + segment + request + place + WINDOW + "}");
				assertThat(counted.series()).as(request + place).isEqualTo(read.series());
			}
			long cutAt = BASE.toEpochMilli() + 1_234_567;
			long until = now.toEpochMilli();
			assertThat(presence(project, rules, now, range(cutAt, until) + place, "first_observed_count", "").firstObservedCount())
				.as("first seen in a range" + place).isEqualTo(reach(project, rules, now, until, place) - reach(project, rules, now, cutAt, place));
			for (String dimension : dimensions) {
				String fields = range(EPOCH.toEpochMilli(), until) + place + ",\"acquisition_dimension\":\"" + dimension + "\"";
				assertThat(presence(project, rules, now, fields, "acquisition_breakdown", ",\"limit\":2").acquisition())
					.as("origins by " + dimension + place).isEqualTo(presence(project, rules, now, fields, "acquisition_breakdown",
						",\"limit\":2,\"membership\":\"window\"").acquisition());
				compareMatrix(project, rules, dimension, place);
			}
		}
	}

	private long reach(UUID project, ActorRules rules, Instant now, long until, String place) {
		return presence(project, rules, now, range(EPOCH.toEpochMilli(), until) + place, "retained_reach", "").retainedReach();
	}

	private static String range(long from, long until) {
		return "\"from\":\"" + Instant.ofEpochMilli(from) + "\",\"to\":\"" + Instant.ofEpochMilli(until) + "\"";
	}

	private void compareMatrix(UUID project, ActorRules rules, String dimension, String place) {
		List<CohortMatrixRow> split = matrix(project, rules, place, ",\"split\":\"" + dimension + "\"").rows();
		for (CohortMatrixRow row : split) {
			if (!Set.of("all", "none", "unknown").contains(row.group())) {
				CohortMatrix filtered = matrix(project, rules, place,
					",\"filters\":[{\"key\":\"" + dimension + "\",\"value\":\"" + row.group() + "\"}]");
				assertThat(row.cells()).as(row + place).isEqualTo(cellsOf(filtered, row.periodStart()));
			}
		}
		for (CohortMatrixRow whole : matrix(project, rules, place, "").rows()) {
			assertThat(split.stream().filter((row) -> !row.suppressed() && row.periodStart().equals(whole.periodStart()))
				.mapToLong(CohortMatrixRow::entrants).sum()).as("entrants by " + dimension + place).isEqualTo(whole.suppressed() ? 0 : whole.entrants());
		}
	}

	private static List<CohortMatrixCell> cellsOf(CohortMatrix matrix, LocalDate periodStart) {
		return matrix.rows().stream().filter((row) -> row.periodStart().equals(periodStart)).findFirst().orElseThrow().cells();
	}

	private CohortMatrix matrix(UUID project, ActorRules rules, String place, String options) {
		ActorRetentionService retention = new ActorRetentionService(actorKinds, coverage(), packs, runner, countReader,
			queryProperties, ingestProperties, (resolvedProject, resolvedServer) -> Optional.of(List.of("survival")));
		QueryRequest request = mapper.readValue("{\"source\":\"actors\",\"actor_kind\":\"" + rules.kind() + "\"" + place + WINDOW
			+ ",\"aggregation\":\"retention_curve\",\"cohort_matrix\":{\"period\":\"day\",\"variant\":\"exact\",\"horizon_days\":2,"
			+ "\"minimum_cohort\":1" + options + "}}", QueryRequest.class);
		return retention.query(project, projects.findById(project).orElseThrow(), request).cohortMatrix();
	}

	private UUID segmentOfEveryActor(UUID project) {
		return jdbcTemplate.queryForObject("""
			INSERT INTO saved_segments (project_id, name, kind, predicate, updated_at) VALUES (?, 'everyone', 'actors',
				'{"type":"not","node":{"type":"event_count","event_name":"never","from":"2026-12-04","to":"2026-12-09","min":1}}', now())
			ON CONFLICT (project_id, name) DO UPDATE SET updated_at = now() RETURNING id
			""", UUID.class, project);
	}

	private Object curve(UUID project, ActorRules rules, Instant now, String window, String fields) {
		PresenceResult result = presence(project, rules, now, "\"interval\":\"5m\"," + window, "presence_series", fields);
		return List.of(result.timestamps(), result.series());
	}

	private PresenceResult presence(UUID project, ActorRules rules, Instant now, String fields, String measure, String options) {
		ActorPresenceService presence = new ActorPresenceService(actorKinds, snapshots, runner, presenceReader, countReader,
			queryProperties, ingestProperties, Clock.fixed(now, ZoneOffset.UTC), queryWindows,
			(resolvedProject, resolvedServer) -> Optional.of(List.of("survival")));
		QueryRequest request = mapper.readValue("{\"source\":\"actors\",\"actor_kind\":\"" + rules.kind() + "\"," + fields
			+ ",\"presence\":{\"measure\":\"" + measure + "\"" + options + "}}", QueryRequest.class);
		return presence.query(project, projects.findById(project).orElseThrow(), request).presence();
	}

	/**
	 * Reads the row per actor and place that every actor query starts from. The row of a place where a correction left
	 * nothing is skipped, as a rebuild never writes one.
	 *
	 * @param project the project
	 * @return the rows as text, without the project and the generation
	 */
	private List<String> summaries(UUID project) {
		KindHead head = new KindHeads(jdbcTemplate).load().stream().filter((kind) -> kind.projectId().equals(project))
			.findFirst().orElseThrow();
		String columns = "actor_id, scope, partition_key, own_partition, last_day, days, first_offsets, day_hours, "
			+ "day_streams, activity_days, entry_days, entry_counts, first_entry, session_starts, session_ends, session_connected, "
			+ "session_active, session_streams, session_flags, range_starts, range_ends, range_streams, touched, touch_times, touches";
		String place = "actor_id, scope, partition_key, own_partition";
		String newer = "actor_recent WHERE " + ActorPins.RECENT;
		return client.queryAll("SELECT toString(tuple(" + columns + ")) AS summary FROM (SELECT " + columns
			+ " FROM actor_history WHERE " + ActorPins.BASE + " AND (" + place + ") NOT IN (SELECT " + place + " FROM " + newer
			+ ") UNION ALL SELECT " + columns + " FROM (SELECT * FROM " + newer
			+ " ORDER BY revision DESC LIMIT 1 BY " + place + ")) "
			+ "WHERE notEmpty(days) OR notEmpty(session_starts) ORDER BY summary",
			new ActorPins(head.build(), head.generation(), head.recentGenerations(), head.readableFrom(),
				head.publishedRevision(), head.voidedRevisions(), head.floorDay(), head.ingestCursor(),
				head.routedNames())
				.parameters(project, head.kind())).stream().map((row) -> row.getString("summary")).toList();
	}

	private static String metrics(String... names) {
		return "\"metrics\":[" + Arrays.stream(names)
			.map((name) -> "{\"key\":\"" + name + "\",\"aggregation\":\"" + name + "\"}").collect(Collectors.joining(",")) + "]";
	}

	private static List<GroupEvent> randomHistory(Random random, History history, String actorId) {
		List<GroupEvent> events = new ArrayList<>();
		long at = BASE.toEpochMilli() + random.nextInt(600) * SECOND;
		String reporter = pick(random, REPORTERS);
		boolean proxy = false;
		boolean connected = false;
		for (int i = 0; i < EVENTS_PER_ACTOR; i++) {
			if (random.nextInt(5) == 0) {
				reporter = pick(random, REPORTERS);
				proxy = history == History.MINECRAFT && random.nextBoolean();
			}
			String action = pick(random, connected ? List.of("heartbeat", "heartbeat", "heartbeat", "quit", "switch", "join")
				: List.of("join", "join", "join", "join", "heartbeat", "quit"));
			connected = !action.equals("quit");
			boolean lost = random.nextInt(12) == 0;
			if (!lost && (proxy || !action.equals("switch"))) {
				long received = at + DELAYS[random.nextInt(DELAYS.length)];
				GroupEvent event = new GroupEvent((proxy ? "network." : "player.") + action, actorId, at, received,
					properties(random, action, reporter, proxy));
				events.add(event);
				if (random.nextInt(15) == 0) {
					events.add(new GroupEvent(event.eventName(), actorId, at, received + random.nextInt(2_000_000),
						event.propertiesJson()));
				}
			}
			at += random.nextInt(SILENCE_ODDS) == 0 ? LONG_SILENCE : GAPS[random.nextInt(GAPS.length)];
		}
		return events;
	}

	private static String properties(Random random, String action, String reporter, boolean proxy) {
		StringBuilder json = new StringBuilder("{\"server\":\"").append(reporter).append("\",\"layer\":\"")
			.append(proxy ? "proxy" : "backend").append('"');
		if (action.equals("join") && random.nextInt(3) == 0) {
			json.append(",\"rejoin_grace_ms\":").append(pick(random, List.of("0", "5000", "300000")));
		}
		if (proxy && (action.equals("switch") || action.equals("join"))) {
			json.append(",\"to_server\":\"").append(pick(random, List.of("lobby", "survival", "unregistered"))).append('"');
		}
		if (action.equals("join") && random.nextBoolean()) {
			json.append(",\"join_host\":\"").append(pick(random, List.of("one.example", "two.example"))).append('"');
		}
		if (!proxy && (action.equals("heartbeat") || action.equals("quit"))) {
			json.append(",\"active_ms\":").append(random.nextInt(30_000)).append(",\"window_ms\":30000");
		}
		return json.append('}').toString();
	}

	private static String pick(Random random, List<String> values) {
		return values.get(random.nextInt(values.size()));
	}

	private ActorRules rulesOf(History history) {
		return switch (history) {
			case MINECRAFT -> packs.require("minecraft").presets().get("minecraft");
			case PARTITIONED_LIFECYCLE -> new ActorRules(1, "actor", "Actor", Set.of(),
				new Identity("actor_id", ValueFormat.TEXT), Map.of(), "server", Mode.LIFECYCLE,
				List.of(new Stream("backend", false, List.of("backend"), "player.join", "player.heartbeat", "player.quit", null,
					60, new StreamKeys(null, null, 64, "rejoin_grace_ms", 300_000L,
						new ActivityWindow("active_ms", "window_ms", 300_000L)))), null, List.of(), List.of(), null);
			case INACTIVITY -> new ActorRules(1, "actor", "Actor", Set.of(), new Identity("actor_id", ValueFormat.TEXT),
				Map.of(), null, Mode.INACTIVITY, List.of(), 300, List.of("player.join", "player.heartbeat"), List.of(), null);
		};
	}

	private UUID projectWith(ActorRules rules, History history) {
		UUID project = ActorKindFixtures.seedRulesProject(jdbcTemplate, mapper,
			history == History.MINECRAFT ? "minecraft" : "generic", rules, RETENTION_DAYS, BASE.minus(1, ChronoUnit.DAYS));
		if (history == History.MINECRAFT) {
			registerServer(project, PROXY, null);
			registerServer(project, LOBBY, "lobby");
			registerServer(project, SURVIVAL, "survival");
		}
		return project;
	}

	private void registerServer(UUID projectId, UUID serverId, String proxyBackend) {
		jdbcTemplate.update("""
			INSERT INTO minecraft_servers (project_id, id, name, proxy_id, proxy_backend, software, plugin_version, game_version,
				first_seen, last_seen, position)
			VALUES (?, ?, ?, ?, ?, 'paper', '1.0.0', '1.21.4', TIMESTAMPTZ '2026-12-01 00:00:00+00',
				TIMESTAMPTZ '2026-12-01 00:00:00+00', 0)
			""", projectId, serverId, serverId.toString(), proxyBackend == null ? null : PROXY, proxyBackend);
	}
}

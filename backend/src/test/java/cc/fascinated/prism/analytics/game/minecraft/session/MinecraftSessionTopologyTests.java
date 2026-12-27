package cc.fascinated.prism.analytics.game.minecraft.session;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.session.ReplayEvent;
import cc.fascinated.prism.analytics.actor.service.session.ReplayEvent.Role;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.analytics.actor.service.session.SessionReplay;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.analytics.game.minecraft.server.repository.MinecraftServerRepository;
import cc.fascinated.prism.analytics.game.minecraft.server.service.MinecraftServerService;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.common.time.TimeRanges;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.MinecraftFixtures;
import cc.fascinated.prism.support.ProjectFixtures;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class MinecraftSessionTopologyTests extends IntegrationTestBase {

	private static final Path VECTORS = Path.of("../clients/test-vectors/actors.json");
	private static final long T0 = 1767225600000L;
	private static final long SECOND = 1000L;
	private static final long MINUTE = 60 * SECOND;
	private static final String PROXY = "proxy";
	private static final String BACKEND = "backend";

	@Autowired
	private PackRegistry packRegistry;
	@Autowired
	private MinecraftSessionTopology topology;
	@Autowired
	private MinecraftServerService serverService;
	@Autowired
	private MinecraftServerRepository serverRepository;

	/**
	 * One event of one actor, as the vectors and the tests describe it. {@code stream} is {@code proxy} or
	 * {@code backend}; {@code partition} names the backend server of a backend event.
	 */
	private record Event(String stream, String actor, String partition, String name, long at, long received,
		Map<String, Object> properties) {
	}

	/**
	 * One output row. Network rows have an empty {@code server}; visits have no {@code reason}.
	 */
	private record Row(String actor, String server, String source, long startAt, long endAt, long connectedMs,
		String reason) {
	}

	/**
	 * Every topology case in actors.json, run through the replay of each stream and the Minecraft topology. The expected
	 * rows and distinct players are checked against the output, and each case gets its own project.
	 */
	@Test
	void everyTopologyVectorMatchesTheMinecraftTopology() throws Exception {
		JsonNode root = JsonMapper.builder().build().readTree(Files.readString(VECTORS));
		for (JsonNode vectorCase : root.get("topology")) {
			String caseName = vectorCase.get("name").asString();
			List<Event> events = new ArrayList<>();
			for (JsonNode vectorEvent : vectorCase.get("events")) {
				events.add(vectorEvent(vectorEvent));
			}
			UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
			seedServers(projectId, namesIn(events));

			Output output = run(projectId, events);
			JsonNode expected = vectorCase.get("expected");
			assertThat(output.networkRows()).as(caseName)
				.containsExactlyInAnyOrderElementsOf(expectedNetworkRows(expected));
			assertThat(output.visitRows()).as(caseName).containsExactlyInAnyOrderElementsOf(expectedVisitRows(expected));
			assertThat(output.distinctPlayers()).as(caseName).isEqualTo(expected.get("distinctPlayers").longValue());
		}
	}

	@Test
	void overlappingBackendVisitsCountEachMillisecondOnce() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
		seedServers(projectId, Set.of("lobby", "survival"));

		Output output = run(projectId, List.of(
			backend("p2", "lobby", "player.join", T0, Map.of()),
			backend("p2", "lobby", "player.quit", T0 + 10 * MINUTE, Map.of("reason", "disconnect")),
			backend("p2", "survival", "player.join", T0 + 5 * MINUTE, Map.of()),
			backend("p2", "survival", "player.quit", T0 + 15 * MINUTE, Map.of("reason", "disconnect"))));

		assertThat(output.networkRows()).containsExactlyInAnyOrder(
			new Row("p2", "", BACKEND, T0, T0 + 10 * MINUTE, 10 * MINUTE, "quit"),
			new Row("p2", "", BACKEND, T0 + 10 * MINUTE, T0 + 15 * MINUTE, 5 * MINUTE, "quit"));
		assertThat(output.visitRows()).containsExactlyInAnyOrder(
			new Row("p2", "lobby", BACKEND, T0, T0 + 10 * MINUTE, 10 * MINUTE, null),
			new Row("p2", "survival", BACKEND, T0 + 5 * MINUTE, T0 + 15 * MINUTE, 10 * MINUTE, null));
		assertThat(output.networkRows().stream().mapToLong(Row::connectedMs).sum()).isEqualTo(15 * MINUTE);
	}

	@Test
	void unresolvedAndAmbiguousProxyNamesStayUnattributedWithTheUnknownServerKey() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
		MinecraftFixtures.insertServer(jdbcTemplate, projectId, "lobby-a", UUID.randomUUID(), "lobby", null);
		MinecraftFixtures.insertServer(jdbcTemplate, projectId, "lobby-b", UUID.randomUUID(), "lobby", null);
		MinecraftFixtures.insertServer(jdbcTemplate, projectId, "lobby-c", UUID.randomUUID(), "lobby-c", null);

		Output output = run(projectId, List.of(
			proxy("p3", "network.join", T0, Map.of("to_server", "lobby")),
			proxy("p3", "network.switch", T0 + 5 * MINUTE, Map.of("from_server", "lobby", "to_server", "limbo")),
			proxy("p3", "network.quit", T0 + 10 * MINUTE, Map.of("from_server", "limbo", "reason", "disconnect")),
			backend("p3", "lobby-c", "player.join", T0, Map.of()),
			backend("p3", "lobby-c", "player.quit", T0 + 10 * MINUTE, Map.of("reason", "disconnect"))));

		assertThat(output.networkRows()).containsExactly(
			new Row("p3", "", PROXY, T0, T0 + 10 * MINUTE, 10 * MINUTE, "quit"));
		assertThat(output.visitRows()).containsExactlyInAnyOrder(
			new Row("p3", MinecraftSessionTopology.UNKNOWN_SERVER_PARTITION, PROXY, T0, T0 + 5 * MINUTE, 5 * MINUTE, null),
			new Row("p3", MinecraftSessionTopology.UNKNOWN_SERVER_PARTITION, PROXY, T0 + 5 * MINUTE, T0 + 10 * MINUTE,
				5 * MINUTE, null),
			new Row("p3", "lobby-c", BACKEND, T0, T0 + 10 * MINUTE, 10 * MINUTE, null));
	}

	/**
	 * A join with no later event replays as a session of zero length, which no overlap check sees. Two rows with the
	 * same scope, partition and start make publication fail for the whole project.
	 */
	@Test
	void regressionJoinsInTheSameMillisecondPublishOneSessionPerKey() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
		seedServers(projectId, Set.of("lobby"));

		Output output = run(projectId, List.of(
			proxy("silent", "network.join", T0, Map.of("to_server", "lobby")),
			backend("silent", "lobby", "player.join", T0, Map.of()),
			proxy("silentBackend", "network.join", T0, Map.of("to_server", "lobby")),
			proxy("silentBackend", "network.quit", T0 + MINUTE, Map.of("from_server", "lobby", "reason", "disconnect")),
			backend("silentBackend", "lobby", "player.join", T0, Map.of())));

		assertThat(output.networkRows()).containsExactlyInAnyOrder(
			new Row("silent", "", PROXY, T0, T0, 0, "idle"),
			new Row("silentBackend", "", PROXY, T0, T0 + MINUTE, MINUTE, "quit"));
		assertThat(output.visitRows()).containsExactlyInAnyOrder(
			new Row("silent", "lobby", BACKEND, T0, T0, 0, null),
			new Row("silentBackend", "lobby", PROXY, T0, T0 + MINUTE, MINUTE, null));
	}

	/**
	 * A server without a proxy sends a lone {@code network.join} a few milliseconds before {@code player.join}, so the
	 * entry never gets a heartbeat or quit of its own. That holds for a rejoin within grace too, whose backend session
	 * started before the entry did.
	 */
	@Test
	void regressionDirectEntriesAddNoNetworkSessionBesideTheBackendOne() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
		seedServers(projectId, Set.of("lobby"));
		long rejoin = T0 + MINUTE + 30 * SECOND;

		Output output = run(projectId, List.of(
			proxy("direct", "network.join", T0, Map.of()),
			backend("direct", "lobby", "player.join", T0 + 4, Map.of()),
			backend("direct", "lobby", "player.quit", T0 + MINUTE, Map.of("reason", "disconnected")),
			proxy("direct", "network.join", rejoin, Map.of()),
			backend("direct", "lobby", "player.join", rejoin + 4, Map.of()),
			backend("direct", "lobby", "player.quit", T0 + 5 * MINUTE, Map.of("reason", "disconnected"))));

		long connected = (MINUTE - 4) + (T0 + 5 * MINUTE - rejoin - 4);
		assertThat(output.networkRows()).containsExactly(
			new Row("direct", "", BACKEND, T0 + 4, T0 + 5 * MINUTE, connected, "quit"));
	}

	/**
	 * Replays each stream of each actor and runs the topology over the results.
	 *
	 * @param projectId the project the events were sent to
	 * @param events the events of every actor
	 * @return the network rows and the per-server visits, named by their registered server where one exists
	 */
	private Output run(UUID projectId, List<Event> events) {
		ActorRules rules = packRegistry.require("minecraft").presets().get("minecraft");
		ActorRules.Stream proxyStream = streamFor(rules, true);
		ActorRules.Stream backendStream = streamFor(rules, false);
		long watermark = events.stream().mapToLong(Event::received).max().orElse(T0)
			+ SessionReplay.IDLE_TIMEOUT_MILLIS;
		Map<String, String> serverNames = serverNames(projectId);

		List<Row> networkRows = new ArrayList<>();
		List<Row> visitRows = new ArrayList<>();
		Map<String, List<Event>> eventsByActor = new TreeMap<>();
		events.forEach((event) -> eventsByActor.computeIfAbsent(event.actor(), (actor) -> new ArrayList<>()).add(event));
		for (Map.Entry<String, List<Event>> actorEvents : eventsByActor.entrySet()) {
			String actor = actorEvents.getKey();
			List<SessionReplay.Result> results = new ArrayList<>();
			results.add(replay(projectId, proxyStream, actorEvents.getValue(), watermark));
			results.add(replay(projectId, backendStream, actorEvents.getValue(), watermark));
			for (SessionInterval session : topology.build(projectId, rules, results)) {
				String source = session.streamId().equals(proxyStream.id()) ? PROXY : BACKEND;
				if (session.scope() == Scope.ACTOR) {
					networkRows.add(new Row(actor, "", source, session.startAt(), session.endAt(), TimeRanges.totalLength(session.connectedRanges()),
						session.closeReason().wireValue()));
				} else {
					String server = serverNames.getOrDefault(session.partitionKey(), session.partitionKey());
					visitRows.add(new Row(actor, server, source, session.startAt(), session.endAt(),
						TimeRanges.totalLength(session.connectedRanges()), null));
				}
			}
		}
		long distinctPlayers = networkRows.stream().map(Row::actor).distinct().count();
		return new Output(networkRows, visitRows, distinctPlayers);
	}

	/**
	 * Replays one stream of one actor. Backend events are keyed by their registered server and proxy events are keyed by
	 * nothing: the proxy stream moves partitions, so its partition is carried by its switch events.
	 */
	private SessionReplay.Result replay(UUID projectId, ActorRules.Stream stream, List<Event> actorEvents, long watermark) {
		ActorRules rules = packRegistry.require("minecraft").presets().get("minecraft");
		List<ReplayEvent> replayEvents = new ArrayList<>();
		for (Event event : actorEvents) {
			boolean onStream = stream.movesPartition() ? PROXY.equals(event.stream()) : BACKEND.equals(event.stream());
			if (onStream) {
				String partitionKey = stream.movesPartition() ? "" : serverKey(projectId, event.partition());
				replayEvents.add(new ReplayEvent(event.at(), event.received(), roleOf(stream, event.name()), partitionKey,
					event.properties()));
			}
		}
		replayEvents.sort(ReplayEvent.ORDER);
		SessionReplay replay = new SessionReplay(rules, stream);
		replay.feed(replayEvents);
		return replay.finish(watermark);
	}

	private String serverKey(UUID projectId, String partitionName) {
		return serverService.resolveProxyBackend(projectId, partitionName).map(UUID::toString).orElse(partitionName);
	}

	private static ActorRules.Stream streamFor(ActorRules rules, boolean movesPartition) {
		return rules.streams().stream().filter((stream) -> stream.movesPartition() == movesPartition).findFirst()
			.orElseThrow();
	}

	private static Role roleOf(ActorRules.Stream stream, String name) {
		if (name.equals(stream.join())) {
			return Role.JOIN;
		}
		if (name.equals(stream.quit())) {
			return Role.QUIT;
		}
		if (name.equals(stream.heartbeat())) {
			return Role.HEARTBEAT;
		}
		if (name.equals(stream.switchEvent())) {
			return Role.MOVE;
		}
		return Role.EVIDENCE;
	}

	/**
	 * Maps every registered server ID of the project to the name the vectors use for it.
	 */
	private Map<String, String> serverNames(UUID projectId) {
		Map<String, String> names = new HashMap<>();
		serverRepository.findAll().stream()
			.filter((row) -> row.getId().projectId().equals(projectId))
			.forEach((row) -> names.put(row.getId().id().toString(), row.getName()));
		return names;
	}

	private void seedServers(UUID projectId, Set<String> names) {
		for (String name : names) {
			MinecraftFixtures.insertServer(jdbcTemplate, projectId, name, UUID.randomUUID(), name, null);
		}
	}

	/**
	 * The backend and proxy names an actor's events mention, each seeded as a registered server.
	 */
	private static Set<String> namesIn(List<Event> events) {
		Set<String> names = new TreeSet<>();
		for (Event event : events) {
			if (BACKEND.equals(event.stream())) {
				names.add(event.partition());
			}
			for (String key : List.of("to_server", "from_server")) {
				if (event.properties().get(key) instanceof String name) {
					names.add(name);
				}
			}
		}
		return names;
	}

	private static Event vectorEvent(JsonNode node) {
		String partition = node.get("partition") == null || node.get("partition").isNull()
			? null : node.get("partition").asString();
		return new Event(node.get("stream").asString(), node.get("actor").asString(), partition,
			node.get("name").asString(), node.get("at").longValue(), node.get("received").longValue(),
			properties(node.get("properties")));
	}

	private static Map<String, Object> properties(JsonNode node) {
		Map<String, Object> properties = new LinkedHashMap<>();
		if (node != null && node.isObject()) {
			for (Map.Entry<String, JsonNode> property : node.properties()) {
				properties.put(property.getKey(), property.getValue().asString());
			}
		}
		return properties;
	}

	private static List<Row> expectedNetworkRows(JsonNode expected) {
		List<Row> rows = new ArrayList<>();
		for (JsonNode session : expected.get("networkSessions")) {
			rows.add(new Row(session.get("actor").asString(), "", session.get("source").asString(),
				session.get("startAt").longValue(), session.get("endAt").longValue(),
				session.get("connectedMs").longValue(), session.get("reason").asString()));
		}
		return rows;
	}

	private static List<Row> expectedVisitRows(JsonNode expected) {
		List<Row> rows = new ArrayList<>();
		for (JsonNode visit : expected.get("serverVisits")) {
			rows.add(new Row(visit.get("actor").asString(), visit.get("server").asString(),
				visit.get("source").asString(), visit.get("startAt").longValue(), visit.get("endAt").longValue(),
				visit.get("connectedMs").longValue(), null));
		}
		return rows;
	}

	private static Event proxy(String actor, String name, long at, Map<String, Object> properties) {
		return new Event(PROXY, actor, null, name, at, at + SECOND, properties);
	}

	private static Event backend(String actor, String server, String name, long at, Map<String, Object> properties) {
		return new Event(BACKEND, actor, server, name, at, at + SECOND, properties);
	}

	private record Output(List<Row> networkRows, List<Row> visitRows, long distinctPlayers) {
	}
}

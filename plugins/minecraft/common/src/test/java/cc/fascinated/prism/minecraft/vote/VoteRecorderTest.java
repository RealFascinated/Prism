package cc.fascinated.prism.minecraft.vote;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.fascinated.prism.client.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

final class VoteRecorderTest {

	private static final UUID STEVE_ID = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

	@Test
	void testRecordsKnownPlayerWithItsSiteAndFacts() {
		List<Point> queued = new ArrayList<>();
		VoteRecorder recorder = new VoteRecorder(knownPlayers(Map.of("Steve", STEVE_ID)), (point) -> queued.add(point));

		recorder.record(" Planet Minecraft ", "Steve");

		Point point = queued.get(0);
		assertEquals("player.vote", point.name());
		assertEquals("player", point.actor().kind());
		assertEquals(STEVE_ID.toString(), point.actor().id());
		assertEquals(Map.of("layer", "backend", "player_uuid", STEVE_ID.toString(), "player_name", "Steve", "site", "Planet Minecraft"),
			point.properties());
		assertEquals(1, recorder.tally().recorded());
	}

	@Test
	void testCountsUnknownPlayerAndQueuesNothing() {
		List<Point> queued = new ArrayList<>();
		VoteRecorder recorder = new VoteRecorder(knownPlayers(Map.of()), (point) -> queued.add(point));

		recorder.record("Planet Minecraft", "Nobody");
		recorder.record("Planet Minecraft", null);

		assertTrue(queued.isEmpty());
		assertEquals(2, recorder.tally().skippedUnknownPlayer());
		assertEquals(0, recorder.tally().skippedInvalidSite());
	}

	@Test
	void testCountsInvalidSiteWithoutLookingUpThePlayer() {
		List<Point> queued = new ArrayList<>();
		VoteRecorder recorder = new VoteRecorder(knownPlayers(Map.of("Steve", STEVE_ID)), (point) -> queued.add(point));

		recorder.record("bad/site", "Steve");

		assertTrue(queued.isEmpty());
		assertEquals(1, recorder.tally().skippedInvalidSite());
		assertEquals(0, recorder.tally().skippedUnknownPlayer());
	}

	private static Function<String, Optional<UUID>> knownPlayers(Map<String, UUID> players) {
		return (username) -> Optional.ofNullable(players.get(username));
	}
}

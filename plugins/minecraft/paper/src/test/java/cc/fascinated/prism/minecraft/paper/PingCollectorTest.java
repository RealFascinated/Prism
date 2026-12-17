package cc.fascinated.prism.minecraft.paper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.fascinated.prism.client.Actor;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PingCollectorTest {

	private static final UUID PLAYER_ID = UUID.fromString("0190f0a0-0000-7000-8000-000000000001");
	private static final Actor PLAYER = new Actor("player", PLAYER_ID.toString());

	@Test
	void aValidReadingIsSentWithTheHeartbeat() {
		PingCollector collector = new PingCollector(() -> true);
		collector.record(PLAYER_ID, 42);

		assertEquals(42, collector.heartbeatProperties(PLAYER).get("ping_ms"));
	}

	@ParameterizedTest
	@ValueSource(ints = {-1, PingCollector.MAX_PING_MILLIS + 1})
	void anOutOfRangeReadingDropsTheEarlierPing(int invalidPing) {
		PingCollector collector = new PingCollector(() -> true);
		collector.record(PLAYER_ID, 42);
		collector.record(PLAYER_ID, invalidPing);

		assertTrue(collector.heartbeatProperties(PLAYER).isEmpty());
	}

	@Test
	void noPingIsSentWhileSamplingIsOff() {
		AtomicBoolean enabled = new AtomicBoolean(true);
		PingCollector collector = new PingCollector(enabled::get);
		collector.record(PLAYER_ID, 42);
		enabled.set(false);

		assertTrue(collector.heartbeatProperties(PLAYER).isEmpty());
	}

	@Test
	void aQuitPlayersPingIsForgotten() {
		PingCollector collector = new PingCollector(() -> true);
		collector.record(PLAYER_ID, 42);
		collector.forget(PLAYER_ID);

		assertTrue(collector.heartbeatProperties(PLAYER).isEmpty());
	}
}

package cc.fascinated.prism.analytics.query.compiler.actor;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.query.config.QueryProperties;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ActorPresenceCompilerTests {

	private static final UUID PROJECT_ID = UUID.fromString("018f3c2a-7b8c-7d4e-9f10-0000000000aa");
	private static final String KIND = "player";
	private static final int RETENTION_DAYS = 30;
	private static final Instant HISTORY = Instant.parse("2026-12-02T00:00:00Z");
	private static final Instant WATERMARK = Instant.parse("2026-12-10T12:00:00Z");
	private static final String DAY_START = "2026-12-05T00:00:00Z";
	private static final String DAY_END = "2026-12-06T00:00:00Z";

	@Test
	void scanLongerThanTheBudgetAnswersOverBudget() {
		QueryProperties tightBudget = new QueryProperties(Duration.ofDays(400), 2000, 720, 100, 50, 3, 10, 100,
			1_000_000L, Duration.ofSeconds(10), 2_147_483_648L, 1_000_000_000L, Duration.ofDays(7), 50, 100, 128,
			Duration.ofMillis(500), 20, Duration.ofDays(1825), 2700, Duration.ofDays(1), 250000L, 90);
		ActorPresencePlan plan = new ActorPresencePlan(PROJECT_ID, KIND, PresenceMeasure.RETAINED_REACH,
			List.of("player.join"), List.of(), "server", null, false, Instant.parse(DAY_START),
			Instant.parse(DAY_END), Instant.parse(DAY_START).toEpochMilli(), 0L, 0, null, false, 10, RETENTION_DAYS);
		ActorCoverage coverage = new ActorCoverage(WATERMARK, LocalDate.ofInstant(HISTORY, ZoneOffset.UTC), true,
			Duration.ofDays(7), 1L, 1L);

		CompiledActorPresence compiled = ActorPresenceCompiler.compile(plan, coverage, WATERMARK, tightBudget);

		assertThat(compiled.status()).isEqualTo(CompiledActorPresence.OVER_BUDGET);
	}
}

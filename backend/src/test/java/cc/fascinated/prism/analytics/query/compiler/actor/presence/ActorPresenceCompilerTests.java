package cc.fascinated.prism.analytics.query.compiler.actor.presence;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorCoverage;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.support.TestPins;
import cc.fascinated.prism.support.TestProperties;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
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
		QueryProperties tightBudget = TestProperties.query(Map.of("prism.query.retained-scan-budget", "1d"));
		ActorPresencePlan plan = new ActorPresencePlan(PROJECT_ID, KIND, PresenceMeasure.RETAINED_REACH,
			List.of("player.join"), null, false, Instant.parse(DAY_START),
			Instant.parse(DAY_END), Instant.parse(DAY_START).toEpochMilli(), 0L, 0, null, false, 10, RETENTION_DAYS);
		ActorCoverage coverage = new ActorCoverage(WATERMARK, LocalDate.ofInstant(HISTORY, ZoneOffset.UTC), false,
			Duration.ofDays(7), TestPins.PINS);

		CompiledActorPresence compiled = ActorPresenceCompiler.compile(plan, coverage, WATERMARK, tightBudget);

		assertThat(compiled.status()).isEqualTo(CompiledActorPresence.OVER_BUDGET);
	}
}

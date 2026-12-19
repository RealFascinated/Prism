package cc.fascinated.prism.analytics.actor.service.maintenance;

import static cc.fascinated.prism.support.SessionFixtures.BASE;
import static cc.fascinated.prism.support.SessionFixtures.KIND;
import static cc.fascinated.prism.support.SessionFixtures.RETENTION_DAYS;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.SessionStoreTestBase;
import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Identity;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Stream;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorReceiptScanner.ScanWindow;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import cc.fascinated.prism.analytics.actor.service.session.SessionRow;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseTimestamps;
import cc.fascinated.prism.support.SessionFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.mock;
import cc.fascinated.prism.analytics.actor.repository.ActorOpenActorRepository;

class ActorReceiptScannerTests extends SessionStoreTestBase {

	private static final long SECOND = 1000L;
	private static final long PUBLISH_AT = BASE + 3_600 * SECOND;
	private static final long HORIZON = PUBLISH_AT - 35 * SECOND;
	private static final long PREVIOUS_HORIZON = BASE + 1_000 * SECOND;
	private static final ActorRules RULES = new ActorRules(1, KIND, "Actor", Set.of(),
		new Identity("actor_id", ValueFormat.TEXT), Map.of(), null, Mode.LIFECYCLE,
		List.of(new Stream("backend", false, List.of("backend"), "player.join", "player.heartbeat", "player.quit", null,
			60, null)), null, List.of(), List.of(), null);
	private static final ActorBuildProperties PROPERTIES = new ActorBuildProperties(Duration.ofSeconds(30),
		Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofMinutes(5), Duration.ofHours(1), true);

	private final UUID projectId = UUID.randomUUID();
	private final UUID otherProjectId = UUID.randomUUID();
	private ActorReceiptScanner scanner;

	@BeforeEach
	void createScanner() {
		scanner = new ActorReceiptScanner(client, PROPERTIES, reader, mock(ActorOpenActorRepository.class));
	}

	@Test
	void receiptsInsideTheWindowAndItsOverlapMarkActorsDirty() {
		insertEvent(projectId, "player.join", "inside", BASE + 1_005 * SECOND, BASE + 1_005 * SECOND);
		insertEvent(projectId, "player.join", "overlap", BASE + 990 * SECOND, BASE + 990 * SECOND);
		insertEvent(projectId, "player.join", "before", BASE + 940 * SECOND, BASE + 940 * SECOND);
		insertEvent(projectId, "player.join", "after", BASE + 1_010 * SECOND, HORIZON + SECOND);

		List<String> dirty = scan(projectId, 1L, PREVIOUS_HORIZON, HORIZON);

		assertThat(dirty).containsExactly("inside", "overlap");
	}

	@Test
	void heartbeatsMarkDirtyOnlyActorsWithAnOpenSession() {
		insertEvent(projectId, "player.heartbeat", "idle", BASE + 1_005 * SECOND, BASE + 1_005 * SECOND);
		insertEvent(projectId, "player.heartbeat", "open", BASE + 1_005 * SECOND, BASE + 1_005 * SECOND);
		insertEvent(projectId, "player.join", "active", BASE + 1_005 * SECOND, BASE + 1_005 * SECOND);
		SessionFixtures.insertStoredSessions(client, List.of(openSession(projectId, "open")));

		assertThat(scan(projectId, 2L, PREVIOUS_HORIZON, HORIZON)).containsExactly("active");
		assertThat(scan(projectId, 3L, PREVIOUS_HORIZON, HORIZON)).containsExactly("active", "open");
	}

	@Test
	void eventsDueAfterTheWatermarkPassTheirTimeAreScannedLater() {
		long futureEventAt = BASE + 4_000 * SECOND;
		insertEvent(projectId, "player.join", "future", futureEventAt, BASE + 1_500 * SECOND);

		assertThat(scan(projectId, 1L, PREVIOUS_HORIZON, HORIZON)).isEmpty();

		long laterHorizon = HORIZON + 1_000 * SECOND;
		assertThat(scan(projectId, 1L, HORIZON, laterHorizon)).containsExactly("future");
	}

	@Test
	void firstRunReadsRetainedEventsOnlyAndNeverAnotherProject() {
		insertEvent(projectId, "player.join", "recent", BASE, BASE);
		insertEvent(projectId, "player.join", "expired", BASE - 2 * 86_400 * SECOND, BASE - 2 * 86_400 * SECOND);
		insertEvent(otherProjectId, "player.join", "other", BASE, BASE);

		ScanWindow firstRun = new ScanWindow(Instant.ofEpochMilli(PUBLISH_AT), Instant.ofEpochMilli(HORIZON), null, 1);
		List<String> dirty = scanner.scan(projectId, KIND, RULES, 0L, firstRun);

		assertThat(dirty).containsExactly("recent");
	}

	@Test
	void rotatingPassReachesOlderReceiptsOneSlotPerPublication() {
		insertEvent(projectId, "player.join", "older", BASE + 900 * SECOND, BASE + 900 * SECOND);

		assertThat(scan(projectId, 0L, PREVIOUS_HORIZON, HORIZON)).containsExactly("older");
		assertThat(scan(projectId, 1L, PREVIOUS_HORIZON, HORIZON)).isEmpty();
	}

	@Test
	void eventsTimestampedBeforeASevenDayOutageAreStillReplayed() {
		long outageEventAt = PREVIOUS_HORIZON - 8 * 86_400 * SECOND;
		insertEvent(projectId, "player.join", "returned", outageEventAt, HORIZON - 5 * SECOND);

		assertThat(scan(projectId, 1L, PREVIOUS_HORIZON, HORIZON)).containsExactly("returned");
	}

	@Test
	void movingHistoryFloorDropsEventsThatAgedOut() {
		long publishAt = BASE + 2 * 86_400 * SECOND;
		long horizon = publishAt - 35 * SECOND;
		insertEvent(projectId, "player.join", "aged", BASE + 1_000 * SECOND, BASE + 1_000 * SECOND);
		insertEvent(projectId, "player.join", "fresh", BASE + 86_500 * SECOND, BASE + 86_500 * SECOND);

		ScanWindow oneDay = new ScanWindow(Instant.ofEpochMilli(publishAt), Instant.ofEpochMilli(horizon), null, 1);
		assertThat(scanner.scan(projectId, KIND, RULES, 0L, oneDay)).containsExactly("fresh");
		ScanWindow tenDays = new ScanWindow(Instant.ofEpochMilli(publishAt), Instant.ofEpochMilli(horizon), null, 10);
		assertThat(scanner.scan(projectId, KIND, RULES, 0L, tenDays)).containsExactly("aged", "fresh");
	}

	@Test
	void oversizedHorizonIsSplitIntoSpansFromThePreviousWatermark() {
		Instant previous = Instant.ofEpochMilli(PREVIOUS_HORIZON);

		assertThat(scanner.cappedHorizon(Instant.ofEpochMilli(BASE + 10_000 * SECOND), previous))
			.isEqualTo(previous.plus(Duration.ofHours(1)));
	}

	@Test
	void regressionChangeCheckWithThousandsOfKindsStaysUnderTheHttpFieldLimit() {
		insertEvent(projectId, "player.join", "inside", BASE + 1_005 * SECOND, BASE + 1_005 * SECOND);
		List<ActorReceiptScanner.ChangeTarget> targets = new java.util.ArrayList<>();
		for (int index = 0; index < 3_000; index++) {
			UUID target = index == 2_500 ? projectId : UUID.randomUUID();
			targets.add(new ActorReceiptScanner.ChangeTarget(target + ":" + KIND, target, KIND,
				Instant.ofEpochMilli(PREVIOUS_HORIZON), Instant.ofEpochMilli(HORIZON),
				Instant.ofEpochMilli(BASE - 1_000 * SECOND)));
		}

		assertThat(scanner.kindsWithReceiptChanges(targets)).containsExactly(projectId + ":" + KIND);
	}

	private List<String> scan(UUID scannedProject, long publishedRevision, long previousHorizon, long horizon) {
		ScanWindow window = new ScanWindow(Instant.ofEpochMilli(horizon + 35 * SECOND),
			Instant.ofEpochMilli(horizon), Instant.ofEpochMilli(previousHorizon), RETENTION_DAYS);
		return scanner.scan(scannedProject, KIND, RULES, publishedRevision, window);
	}

	private static SessionRow openSession(UUID project, String actorId) {
		return new SessionRow(project, KIND, actorId, "", Scope.ACTOR, "", 3L, false, BASE + 1_000 * SECOND,
			BASE + 1_000 * SECOND, BASE + 1_000 * SECOND, List.of(new Range(BASE + 1_000 * SECOND, BASE + 1_000 * SECOND)),
			List.of(), 0L, CloseReason.OPEN, false, false, false, Map.of(), RETENTION_DAYS);
	}

	private static void insertEvent(UUID project, String eventName, String actorId, long timestamp, long receivedAt) {
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, received_at, "
			+ "retention_days, properties) VALUES ('" + project + "', '" + KIND + "', '" + eventName + "', '" + actorId
			+ "', '" + ClickHouseTimestamps.FORMATTER.format(Instant.ofEpochMilli(timestamp)) + "', '"
			+ ClickHouseTimestamps.FORMATTER.format(Instant.ofEpochMilli(receivedAt)) + "', " + RETENTION_DAYS + ", '{}')")
			.join();
	}
}

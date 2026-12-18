package cc.fascinated.prism.analytics.actor.service.session;

import static cc.fascinated.prism.support.SessionFixtures.BASE;
import static cc.fascinated.prism.support.SessionFixtures.KIND;
import static cc.fascinated.prism.support.SessionFixtures.RETENTION_DAYS;
import static cc.fascinated.prism.support.SessionFixtures.quitSession;
import static cc.fascinated.prism.support.SessionFixtures.target;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.SessionStoreTestBase;
import cc.fascinated.prism.support.SessionFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class SessionReaderTests extends SessionStoreTestBase {

	private final UUID projectId = UUID.randomUUID();
	private final UUID otherProjectId = UUID.randomUUID();
	private final SessionInterval session = quitSession(0, 60_000);

	@Test
	void pinnedReadSeesTheNewestVersionAtOrBelowTheRevision() {
		publish(target(projectId, "a1", 1), List.of(session), List.of());
		publish(target(projectId, "a1", 2), List.of(quitSession(0, 90_000)),
			newest(projectId, "a1"));
		publish(target(projectId, "a1", 3), List.of(), newest(projectId, "a1"));

		assertThat(visibleEnds(1)).containsExactly(BASE + 60_000);
		assertThat(visibleEnds(2)).containsExactly(BASE + 90_000);
		assertThat(visibleEnds(3)).isEmpty();

		List<SessionRow> newest = newest(projectId, "a1");
		assertThat(newest).hasSize(1);
		assertThat(newest.getFirst().superseded()).isTrue();
	}

	@Test
	void readsOnlyTheProjectAndKindThatAreBound() {
		publish(target(projectId, "a1", 1), List.of(session), List.of());
		publish(target(otherProjectId, "a1", 1), List.of(quitSession(0, 120_000)), List.of());
		SessionFixtures.insertStoredSessions(client, SessionDiff.diff(
			new SessionDiff.Target(projectId, "other", "a1", 1, RETENTION_DAYS, BASE), List.of(session), List.of()));

		assertThat(visibleEnds(1)).containsExactly(BASE + 60_000);

		publish(target(projectId, "a2", 1), List.of(quitSession(0, 30_000), quitSession(60_000, 90_000)), List.of());
		Map<String, List<SessionRow>> newestByActor = reader.newestVersionsOfActors(projectId, KIND,
			List.of("a1", "a2", "a3"));
		assertThat(newestByActor).containsOnlyKeys("a1", "a2");
		assertThat(newestByActor.get("a1")).extracting(SessionRow::endAt).containsExactly(BASE + 60_000);
		assertThat(newestByActor.get("a2")).extracting(SessionRow::endAt).containsExactly(BASE + 30_000, BASE + 90_000);
	}

	@Test
	void readBatchesKeepEveryActorInOrderWithinTheCountAndLengthBounds() {
		List<String> shortIds = IntStream.range(0, 1_001).mapToObj((i) -> "a" + i).toList();
		assertThat(SessionReader.readBatches(shortIds)).extracting(List::size).containsExactly(500, 500, 1);
		assertThat(SessionReader.readBatches(shortIds).stream().flatMap(List::stream).toList()).isEqualTo(shortIds);

		List<String> longIds = IntStream.range(0, 130).mapToObj((i) -> String.valueOf(i).repeat(1_024).substring(0, 1_024))
			.toList();
		assertThat(SessionReader.readBatches(longIds)).extracting(List::size).containsExactly(64, 64, 2);
		assertThat(SessionReader.readBatches(List.of())).isEmpty();
	}

	@Test
	void windowExcludesASessionThatEndsAtItsStartAndIncludesOneThatCrossesIt() {
		publish(target(projectId, "a1", 1), List.of(session), List.of());

		assertThat(reader.visibleSessions(projectId, KIND, 1, BASE + 60_000, BASE + 120_000)).isEmpty();
		assertThat(reader.visibleSessions(projectId, KIND, 1, BASE + 59_999, BASE + 120_000)).hasSize(1);
		assertThat(reader.visibleSessions(projectId, KIND, 1, BASE, BASE)).isEmpty();
	}

	@Test
	void newestVersionEndDecidesOverlapEvenWhenAnOlderVersionEndedLater() {
		publish(target(projectId, "a1", 1), List.of(quitSession(0, 120_000)), List.of());
		publish(target(projectId, "a1", 2), List.of(quitSession(0, 30_000)),
			newest(projectId, "a1"));

		assertThat(reader.visibleSessions(projectId, KIND, 2, BASE + 60_000, BASE + 120_000)).isEmpty();
	}

	@Test
	void carryInIsTheLatestEndOfVisibleSessionsStartedBeforeTheWindow() {
		publish(target(projectId, "a1", 1), List.of(quitSession(0, 60_000), quitSession(120_000, 300_000)), List.of());

		assertThat(reader.carryInMaxEnd(projectId, KIND, 1, BASE)).isEmpty();
		assertThat(reader.carryInMaxEnd(projectId, KIND, 1, BASE + 100_000))
			.contains(Instant.ofEpochMilli(BASE + 60_000));
		assertThat(reader.carryInMaxEnd(projectId, KIND, 1, BASE + 200_000))
			.contains(Instant.ofEpochMilli(BASE + 300_000));
	}

	private List<Long> visibleEnds(long revision) {
		return reader.visibleSessions(projectId, KIND, revision, BASE, BASE + 1_000_000).stream()
			.map(SessionRow::endAt).toList();
	}

	private List<SessionRow> newest(UUID owner, String actorId) {
		return reader.newestVersionsOfActors(owner, KIND, List.of(actorId)).getOrDefault(actorId, List.of());
	}
}

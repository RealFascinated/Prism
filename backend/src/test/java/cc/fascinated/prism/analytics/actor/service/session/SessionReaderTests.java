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
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SessionReaderTests extends SessionStoreTestBase {

	private final UUID projectId = UUID.randomUUID();
	private final UUID otherProjectId = UUID.randomUUID();
	private final SessionInterval session = quitSession(0, 60_000);

	@Test
	void pinnedReadSeesTheNewestVersionAtOrBelowTheRevision() {
		publish(target(projectId, "a1", 1), List.of(session), List.of());
		publish(target(projectId, "a1", 2), List.of(quitSession(0, 90_000)),
			reader.newestVersionsOfActor(projectId, KIND, "a1"));
		publish(target(projectId, "a1", 3), List.of(), reader.newestVersionsOfActor(projectId, KIND, "a1"));

		assertThat(visibleEnds(1)).containsExactly(BASE + 60_000);
		assertThat(visibleEnds(2)).containsExactly(BASE + 90_000);
		assertThat(visibleEnds(3)).isEmpty();
	}

	@Test
	void supersededVersionsStayHiddenButRemainTheNewestStoredVersion() {
		publish(target(projectId, "a1", 1), List.of(session), List.of());
		publish(target(projectId, "a1", 2), List.of(), reader.newestVersionsOfActor(projectId, KIND, "a1"));

		assertThat(visibleEnds(2)).isEmpty();
		List<SessionRow> newest = reader.newestVersionsOfActor(projectId, KIND, "a1");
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
		assertThat(reader.newestVersionsOfActor(projectId, KIND, "a1")).hasSize(1);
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
			reader.newestVersionsOfActor(projectId, KIND, "a1"));

		assertThat(reader.visibleSessions(projectId, KIND, 2, BASE + 60_000, BASE + 120_000)).isEmpty();
	}

	@Test
	void visibleRowsCarryTheirRangesAndAttributes() {
		publish(target(projectId, "a1", 1), List.of(session), List.of());

		SessionRow row = reader.visibleSessions(projectId, KIND, 1, BASE, BASE + 120_000).getFirst();

		assertThat(row.connectedRanges()).isEqualTo(session.connectedRanges());
		assertThat(row.context()).isEqualTo(session.attributes());
		assertThat(row.closeReason()).isEqualTo(SessionInterval.CloseReason.QUIT);
		assertThat(row.retentionDays()).isEqualTo(RETENTION_DAYS);
	}

	@Test
	void carryInIsEmptyWhenNoVisibleSessionStartedBeforeTheWindow() {
		publish(target(projectId, "a1", 1), List.of(session), List.of());

		assertThat(reader.carryInMaxEnd(projectId, KIND, 1, BASE)).isEmpty();
	}

	@Test
	void carryInIsTheLatestEndOfVisibleSessionsStartedBeforeTheWindow() {
		publish(target(projectId, "a1", 1), List.of(quitSession(0, 60_000), quitSession(120_000, 300_000)), List.of());

		assertThat(reader.carryInMaxEnd(projectId, KIND, 1, BASE + 100_000))
			.contains(Instant.ofEpochMilli(BASE + 60_000));
		assertThat(reader.carryInMaxEnd(projectId, KIND, 1, BASE + 200_000))
			.contains(Instant.ofEpochMilli(BASE + 300_000));
	}

	private List<Long> visibleEnds(long revision) {
		return reader.visibleSessions(projectId, KIND, revision, BASE, BASE + 1_000_000).stream()
			.map(SessionRow::endAt).toList();
	}
}

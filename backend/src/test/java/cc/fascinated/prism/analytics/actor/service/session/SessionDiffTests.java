package cc.fascinated.prism.analytics.actor.service.session;

import static cc.fascinated.prism.support.SessionFixtures.BASE;
import static cc.fascinated.prism.support.SessionFixtures.KIND;
import static cc.fascinated.prism.support.SessionFixtures.quitSession;
import static cc.fascinated.prism.support.SessionFixtures.target;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.support.SessionStoreTestBase;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SessionDiffTests extends SessionStoreTestBase {

	private final UUID projectId = UUID.randomUUID();
	private final SessionInterval first = quitSession(0, 60_000);
	private final SessionInterval second = quitSession(3_600_000, 3_660_000);

	@Test
	void unchangedReplayWritesZeroRows() {
		publish(target(projectId, "a1", 1), List.of(first, second), List.of());

		List<SessionRow> writes = SessionDiff.diff(target(projectId, "a1", 2), List.of(first, second),
			reader.newestVersionsOfActor(projectId, KIND, "a1"));

		assertThat(writes).isEmpty();
	}

	@Test
	void changedSessionWritesOneNewVersionAtTheNewRevision() {
		publish(target(projectId, "a1", 1), List.of(first, second), List.of());
		SessionInterval extended = quitSession(3_600_000, 3_700_000);

		List<SessionRow> writes = publish(target(projectId, "a1", 2), List.of(first, extended),
			reader.newestVersionsOfActor(projectId, KIND, "a1"));

		assertThat(writes).hasSize(1);
		SessionRow version = writes.getFirst();
		assertThat(version.publishRevision()).isEqualTo(2);
		assertThat(version.superseded()).isFalse();
		assertThat(version.startAt()).isEqualTo(BASE + 3_600_000);
		assertThat(version.endAt()).isEqualTo(BASE + 3_700_000);
	}

	@Test
	void vanishedSessionWritesOneTombstone() {
		publish(target(projectId, "a1", 1), List.of(first, second), List.of());

		List<SessionRow> writes = publish(target(projectId, "a1", 2), List.of(first),
			reader.newestVersionsOfActor(projectId, KIND, "a1"));

		assertThat(writes).hasSize(1);
		SessionRow tombstone = writes.getFirst();
		assertThat(tombstone.superseded()).isTrue();
		assertThat(tombstone.publishRevision()).isEqualTo(2);
		assertThat(tombstone.startAt()).isEqualTo(BASE + 3_600_000);
		assertThat(tombstone.endAt()).isEqualTo(BASE + 3_660_000);
	}

	@Test
	void alreadySupersededSessionIsNotTombstonedAgain() {
		publish(target(projectId, "a1", 1), List.of(first, second), List.of());
		publish(target(projectId, "a1", 2), List.of(first), reader.newestVersionsOfActor(projectId, KIND, "a1"));

		List<SessionRow> writes = SessionDiff.diff(target(projectId, "a1", 3), List.of(first),
			reader.newestVersionsOfActor(projectId, KIND, "a1"));

		assertThat(writes).isEmpty();
	}

	@Test
	void reappearingSessionIsWrittenAgainAfterItsTombstone() {
		publish(target(projectId, "a1", 1), List.of(first), List.of());
		publish(target(projectId, "a1", 2), List.of(), reader.newestVersionsOfActor(projectId, KIND, "a1"));

		List<SessionRow> writes = publish(target(projectId, "a1", 3), List.of(first),
			reader.newestVersionsOfActor(projectId, KIND, "a1"));

		assertThat(writes).hasSize(1);
		assertThat(writes.getFirst().superseded()).isFalse();
		assertThat(writes.getFirst().publishRevision()).isEqualTo(3);
	}

	@Test
	void partitionSessionsAreKeyedByPartitionAsWellAsStart() {
		SessionInterval atPartitionOne = new SessionInterval("join", Scope.PARTITION, "p1", BASE, BASE + 60_000,
			List.of(new Range(BASE, BASE + 60_000)), List.of(), SessionInterval.CloseReason.QUIT, false,
			0L, Map.of(), List.of());
		SessionInterval atPartitionTwo = new SessionInterval("join", Scope.PARTITION, "p2", BASE, BASE + 60_000,
			List.of(new Range(BASE, BASE + 60_000)), List.of(), SessionInterval.CloseReason.QUIT, false,
			0L, Map.of(), List.of());

		List<SessionRow> writes = SessionDiff.diff(target(projectId, "a1", 1),
			List.of(atPartitionOne, atPartitionTwo), List.of());

		assertThat(writes).hasSize(2);
	}

	@Test
	void duplicateReplayedKeyIsRejected() {
		assertThatThrownBy(() -> SessionDiff.diff(target(projectId, "a1", 1), List.of(first, first), List.of()))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void storedVersionNewerThanTheTargetIsRejected() {
		publish(target(projectId, "a1", 2), List.of(first), List.of());

		assertThatThrownBy(() -> SessionDiff.diff(target(projectId, "a1", 1), List.of(first),
			reader.newestVersionsOfActor(projectId, KIND, "a1")))
			.isInstanceOf(IllegalArgumentException.class);
	}
}

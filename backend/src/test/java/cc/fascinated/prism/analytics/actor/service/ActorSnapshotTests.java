package cc.fascinated.prism.analytics.actor.service;

import static cc.fascinated.prism.support.SessionFixtures.BASE;
import static cc.fascinated.prism.support.SessionFixtures.KIND;
import static cc.fascinated.prism.support.SessionFixtures.quitSession;
import static cc.fascinated.prism.support.SessionFixtures.target;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService.ActorSnapshot;
import cc.fascinated.prism.analytics.actor.service.session.SessionDiff;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.analytics.actor.service.session.SessionReader;
import cc.fascinated.prism.analytics.actor.service.session.SessionRow;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.SessionFixtures;
import com.clickhouse.client.api.Client;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ActorSnapshotTests extends IntegrationTestBase {

	private static final String ACTOR = "a1";
	/** The largest retention a Postgres project accepts. */
	private static final int PROJECT_RETENTION_DAYS = 1825;

	@Autowired
	private ActorSnapshotService snapshots;
	@Autowired
	private ActorKindService actorKinds;
	@Autowired
	private SessionReader reader;
	@Autowired
	private Client client;

	private UUID projectId;
	private UUID otherProjectId;

	@BeforeEach
	void enableGenericKinds() {
		projectId = ProjectFixtures.seedProject(jdbcTemplate, PROJECT_RETENTION_DAYS, false);
		otherProjectId = ProjectFixtures.seedProject(jdbcTemplate, PROJECT_RETENTION_DAYS, false);
		actorKinds.ensureGeneric(projectId);
		actorKinds.ensureGeneric(otherProjectId);
	}

	@Test
	void pinnedReaderNeverSeesAVersionAboveItsRevision() {
		publish(projectId, 1, List.of(quitSession(0, 60_000)));
		publish(projectId, 2, List.of(quitSession(0, 90_000)));
		publish(projectId, 3, List.of());

		publishState(projectId, 1);
		ActorSnapshot atOne = snapshots.snapshot(projectId, KIND, windowStart(), windowEnd());
		assertThat(visibleEnds(projectId, atOne)).containsExactly(BASE + 60_000);
		assertThat(atOne.carryInMaxEnd()).isEqualTo(Instant.ofEpochMilli(BASE + 60_000));

		publishState(projectId, 2);
		ActorSnapshot atTwo = snapshots.snapshot(projectId, KIND, windowStart(), windowEnd());
		assertThat(visibleEnds(projectId, atTwo)).containsExactly(BASE + 90_000);
		assertThat(atTwo.carryInMaxEnd()).isEqualTo(Instant.ofEpochMilli(BASE + 90_000));

		publishState(projectId, 3);
		ActorSnapshot atThree = snapshots.snapshot(projectId, KIND, windowStart(), windowEnd());
		assertThat(visibleEnds(projectId, atThree)).isEmpty();
		assertThat(atThree.carryInMaxEnd()).isNull();
	}

	@Test
	void supersededRowsStayHiddenFromTheSnapshot() {
		publish(projectId, 1, List.of(quitSession(0, 60_000)));
		publish(projectId, 2, List.of());

		publishState(projectId, 2);
		ActorSnapshot snapshot = snapshots.snapshot(projectId, KIND, windowStart(), windowEnd());

		assertThat(visibleEnds(projectId, snapshot)).isEmpty();
		assertThat(snapshot.carryInMaxEnd()).isNull();
	}

	@Test
	void anotherProjectsRowsAreUntouched() {
		publish(otherProjectId, 1, List.of(quitSession(0, 120_000)));
		publish(projectId, 1, List.of(quitSession(0, 60_000)));
		publish(projectId, 2, List.of());

		publishState(otherProjectId, 1);
		ActorSnapshot other = snapshots.snapshot(otherProjectId, KIND, windowStart(), windowEnd());

		assertThat(visibleEnds(otherProjectId, other)).containsExactly(BASE + 120_000);
		assertThat(other.carryInMaxEnd()).isEqualTo(Instant.ofEpochMilli(BASE + 120_000));
	}

	@Test
	void coverageIsUsableOnlyForBuiltUnfencedWindowsInsideTheWatermark() {
		publishState(projectId, 1);
		assertThat(snapshots.snapshot(projectId, KIND, windowStart(), windowEnd()).coverage().usable()).isTrue();

		assertThat(snapshots.snapshot(projectId, KIND, windowStart(), Instant.ofEpochMilli(BASE + 2_000_000))
			.coverage().usable()).isFalse();

		jdbcTemplate.update("UPDATE actor_kinds SET fenced = true WHERE project_id = ?", projectId);
		assertThat(snapshots.snapshot(projectId, KIND, windowStart(), windowEnd()).coverage().usable()).isFalse();

		jdbcTemplate.update("UPDATE actor_kinds SET fenced = false, built_at = NULL, history_from = NULL, "
			+ "receipt_until = NULL WHERE project_id = ?", projectId);
		assertThat(snapshots.snapshot(projectId, KIND, windowStart(), windowEnd()).coverage().usable()).isFalse();
	}

	@Test
	void missingKindIsNotFound() {
		assertThatThrownBy(() -> snapshots.snapshot(projectId, "missing", windowStart(), windowEnd()))
			.isInstanceOf(ApiException.class);
	}

	/**
	 * Publishes one actor's replay at a revision against what is stored, the way the publication does.
	 *
	 * @param owner the project
	 * @param revision the revision to publish at
	 * @param replayed the actor's sessions at that revision, empty when the actor no longer replays any
	 */
	private void publish(UUID owner, long revision, List<SessionInterval> replayed) {
		SessionFixtures.insertStoredSessions(client, SessionDiff.diff(target(owner, ACTOR, revision), replayed,
			reader.newestVersionsOfActor(owner, KIND, ACTOR)));
	}

	/**
	 * Sets the kind's publication pointer and a built, unfenced coverage that spans the test windows.
	 *
	 * @param owner the project
	 * @param publishedRevision the revision readers pin
	 */
	private void publishState(UUID owner, long publishedRevision) {
		jdbcTemplate.update("UPDATE actor_kinds SET published_revision = ?, revision = ?, history_from = ?, "
			+ "receipt_until = ?, built_at = ?, fenced = false WHERE project_id = ? AND kind = ?",
			publishedRevision, publishedRevision, Timestamp.from(Instant.ofEpochMilli(BASE - 86_400_000L)),
			Timestamp.from(Instant.ofEpochMilli(BASE + 1_000_000)), Timestamp.from(Instant.ofEpochMilli(BASE)),
			owner, KIND);
	}

	private List<Long> visibleEnds(UUID owner, ActorSnapshot snapshot) {
		return reader.visibleSessions(owner, KIND, snapshot.publishedRevision(), BASE, BASE + 1_000_000).stream()
			.map(SessionRow::endAt).toList();
	}

	private static Instant windowStart() {
		return Instant.ofEpochMilli(BASE + 100_000);
	}

	private static Instant windowEnd() {
		return Instant.ofEpochMilli(BASE + 200_000);
	}
}

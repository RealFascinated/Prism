package cc.fascinated.prism.analytics.actor.service.maintenance;

import static cc.fascinated.prism.support.SessionFixtures.BASE;
import static cc.fascinated.prism.support.SessionFixtures.KIND;
import static cc.fascinated.prism.support.SessionFixtures.RETENTION_DAYS;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.SessionFixtures.VisibleSession;
import cc.fascinated.prism.support.SessionStoreTestBase;
import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import cc.fascinated.prism.analytics.actor.service.session.SessionRow;
import cc.fascinated.prism.analytics.clickhouse.maintenance.ClickHouseMutations;
import cc.fascinated.prism.support.SessionFixtures;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class VersionCleanupTests extends SessionStoreTestBase {

	private static final long SECOND = 1000L;
	private static final long NOW = BASE + 600 * SECOND;
	private static final ActorBuildProperties PROPERTIES = new ActorBuildProperties(Duration.ofSeconds(30),
		Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofMinutes(5), Duration.ofHours(1));

	private final UUID projectId = UUID.randomUUID();
	private final UUID otherProjectId = UUID.randomUUID();
	private VersionCleanup cleanup;

	@BeforeEach
	void createCleanup() {
		cleanup = new VersionCleanup(client, new ClickHouseMutations(client), PROPERTIES);
	}

	@Test
	void versionsAboveThePublishedRevisionAreRemoved() {
		SessionFixtures.insertStoredSessions(client, List.of(
			version(projectId, "a", 1L, false, BASE + 100 * SECOND, NOW - 60 * SECOND),
			version(projectId, "a", 2L, false, BASE + 100 * SECOND, NOW - 60 * SECOND),
			version(projectId, "a", 3L, false, BASE + 100 * SECOND, NOW - 30 * SECOND)));

		cleanup.cleanup(projectId, KIND, () -> 2L, Instant.ofEpochMilli(NOW));

		assertThat(revisionsOf(projectId, "a")).containsExactly(1L, 2L);
	}

	@Test
	void supersededVersionsGoOnlyAfterTheReaderLifetime() {
		SessionFixtures.insertStoredSessions(client, List.of(
			version(projectId, "old", 1L, false, BASE + 100 * SECOND, BASE),
			version(projectId, "old", 2L, false, BASE + 100 * SECOND, BASE + 100 * SECOND),
			version(projectId, "tombstoned", 1L, false, BASE + 200 * SECOND, BASE),
			version(projectId, "tombstoned", 2L, true, BASE + 200 * SECOND, BASE + 100 * SECOND),
			version(projectId, "recent", 1L, false, BASE + 300 * SECOND, NOW - 60 * SECOND),
			version(projectId, "recent", 2L, false, BASE + 300 * SECOND, NOW - 30 * SECOND)));

		cleanup.cleanup(projectId, KIND, () -> 2L, Instant.ofEpochMilli(NOW));

		assertThat(revisionsOf(projectId, "old")).containsExactly(2L);
		assertThat(revisionsOf(projectId, "tombstoned")).isEmpty();
		assertThat(revisionsOf(projectId, "recent")).containsExactly(1L, 2L);
	}

	@Test
	void otherProjectsAreNeverTouched() {
		SessionFixtures.insertStoredSessions(client, List.of(
			version(projectId, "a", 3L, false, BASE + 100 * SECOND, NOW - 30 * SECOND),
			version(otherProjectId, "a", 1L, false, BASE + 100 * SECOND, BASE),
			version(otherProjectId, "a", 2L, false, BASE + 100 * SECOND, BASE + 100 * SECOND),
			version(otherProjectId, "a", 3L, true, BASE + 100 * SECOND, NOW - 30 * SECOND)));

		cleanup.cleanup(projectId, KIND, () -> 2L, Instant.ofEpochMilli(NOW));

		assertThat(revisionsOf(otherProjectId, "a")).containsExactly(1L, 2L, 3L);
		assertThat(revisionsOf(projectId, "a")).isEmpty();
	}

	@Test
	void regressionManySupersededVersionsAreRemovedInOneRequest() {
		List<SessionRow> rows = new ArrayList<>();
		for (int index = 0; index < 400; index++) {
			String actorId = "bulk" + index;
			rows.add(version(projectId, actorId, 1L, false, BASE + 100 * SECOND, BASE));
			rows.add(version(projectId, actorId, 2L, false, BASE + 100 * SECOND, BASE + 100 * SECOND));
		}
		SessionFixtures.insertStoredSessions(client, rows);

		cleanup.cleanup(projectId, KIND, () -> 2L, Instant.ofEpochMilli(NOW));

		assertThat(revisionsOf(projectId, "bulk0")).containsExactly(2L);
		assertThat(revisionsOf(projectId, "bulk399")).containsExactly(2L);
		assertThat(countVersions(projectId)).isEqualTo(400L);
	}

	@Test
	void regressionOpenSessionKeepsTheAnchorAndEverythingAfterIt() {
		SessionFixtures.insertStoredSessions(client, List.of(
			version(projectId, "open", 1L, false, BASE + 100 * SECOND, BASE),
			version(projectId, "open", 2L, false, BASE + 100 * SECOND, BASE + 100 * SECOND),
			version(projectId, "open", 3L, false, BASE + 100 * SECOND, BASE + 200 * SECOND),
			version(projectId, "open", 4L, false, BASE + 100 * SECOND, NOW - 30 * SECOND)));
		List<Long> pinnedAtAnchorBefore = visibleRevisions(3L);
		List<Long> pinnedAtNewestBefore = visibleRevisions(4L);

		cleanup.cleanup(projectId, KIND, () -> 4L, Instant.ofEpochMilli(NOW));

		assertThat(revisionsOf(projectId, "open")).containsExactly(3L, 4L);
		assertThat(visibleRevisions(3L)).isEqualTo(pinnedAtAnchorBefore);
		assertThat(visibleRevisions(4L)).isEqualTo(pinnedAtNewestBefore);
	}

	private List<Long> visibleRevisions(long pinnedRevision) {
		return SessionFixtures.visibleSessions(client, projectId, KIND, pinnedRevision, BASE, BASE + 1000 * SECOND).stream()
			.map(VisibleSession::publishRevision).toList();
	}

	private long countVersions(UUID project) {
		return client.queryAll("SELECT count() AS total FROM actor_sessions WHERE project_id = {projectId:UUID}",
			Map.of("projectId", project.toString())).get(0).getLong("total");
	}

	private List<Long> revisionsOf(UUID project, String actorId) {
		List<Long> revisions = new ArrayList<>();
		for (GenericRecord record : client.queryAll("SELECT publish_revision FROM actor_sessions "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} AND actor_id = {actorId:String}",
			Map.of("projectId", project.toString(), "actorKind", KIND, "actorId", actorId))) {
			revisions.add(record.getLong("publish_revision"));
		}
		revisions.sort(Comparator.naturalOrder());
		return revisions;
	}

	/**
	 * Builds a stored version of one session that starts at {@code startAt}, written at {@code writtenAt}.
	 */
	private static SessionRow version(UUID project, String actorId, long revision, boolean superseded, long startAt,
		long writtenAt) {
		return new SessionRow(project, KIND, actorId, "", Scope.ACTOR, "", revision, superseded, startAt, startAt + SECOND,
			writtenAt, List.of(new Range(startAt, startAt + SECOND)), List.of(), 0L, CloseReason.QUIT, false, false,
			false, Map.of(), RETENTION_DAYS);
	}
}

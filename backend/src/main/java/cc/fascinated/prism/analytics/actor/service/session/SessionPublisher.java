package cc.fascinated.prism.analytics.actor.service.session;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.analytics.actor.repository.ActorOpenActorRepository;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.common.time.TimeRanges;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorMaintenance;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorReceiptScanner;
import cc.fascinated.prism.analytics.actor.service.maintenance.VersionCleanup;
import cc.fascinated.prism.analytics.clickhouse.write.ClickHouseInserter;
import cc.fascinated.prism.analytics.clickhouse.maintenance.ClickHouseMutations;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseTimestamps;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import tools.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Publishes one actor kind's session versions. The publication freezes a receipt watermark, replays every dirty actor,
 * and writes only the versions that changed at the next revision, as tombstones for sessions that vanished. Those rows
 * stay invisible to readers until {@link ActorSnapshotService#advancePublication} moves the published revision, which is
 * the commit. A publication that loses a guard leaves its rows invisible for {@link VersionCleanup} to remove.
 * <p>
 * A publication holds a non-blocking advisory lock on its kind for its whole transaction, so a second publication of the
 * same kind returns {@link PublicationResult.Outcome#BUSY} at once instead of waiting or racing the first.
 */
@Service
public class SessionPublisher {

	/** Rows per ClickHouse insert, which bounds one batch while a publication writes many actors. */
	private static final int ROWS_PER_INSERT = 5_000;
	/** Actor IDs per Postgres statement when the open actor set of a batch changes. */
	private static final int OPEN_ACTORS_PER_WRITE = 1_000;
	private static final String TABLE = "actor_sessions";
	private static final String ORPHANS_EXIST = "SELECT 1 FROM actor_sessions "
		+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND publish_revision > {revision:UInt64} LIMIT 1";
	/**
	 * Removes the versions a failed attempt left above the published revision. Only a publication that wins the
	 * compare-and-set advances the revision, so every row above it belongs to an attempt that did not publish.
	 */
	private static final String DELETE_ORPHANS = "ALTER TABLE actor_sessions DELETE WHERE project_id = {projectId:UUID} "
		+ "AND actor_kind = {actorKind:String} AND publish_revision > {revision:UInt64}";
	private static final String ACTIVITY_KIND = " WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String}";
	private static final String REVISION_TOTALS = "SELECT count() AS row_count, countIf(superseded = 1) AS tombstone_count, "
		+ "uniqExact(actor_id) AS actor_count, max(toUnixTimestamp64Milli(ended_at)) AS max_end_ms FROM actor_sessions "
		+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} AND publish_revision = {revision:UInt64}";

	private final ActorKindRepository actorKindRepository;
	private final ActorOpenActorRepository openActorRepository;
	private final ActorSnapshotService actorSnapshotService;
	private final ProjectRepository projectRepository;
	private final PackRegistry packRegistry;
	private final SessionTopologies sessionTopologies;
	private final ActorKindService actorKindService;
	private final ActorActivityNames actorActivityNames;
	private final ActorMaintenance actorMaintenance;
	private final ActorReceiptScanner receiptScanner;
	private final ReplayInput replayInput;
	private final SessionReader sessionReader;
	private final ClickHouseInserter inserter;
	private final Client client;
	private final ClickHouseMutations mutations;
	private final ObjectMapper objectMapper;
	private final ActorBuildProperties properties;
	private final TransactionTemplate transactionTemplate;

	/**
	 * Creates the publisher.
	 *
	 * @param actorKindRepository reads the kind row
	 * @param openActorRepository keeps the open and pending actors of the published revision
	 * @param actorSnapshotService makes a publication visible through its guarded advance
	 * @param projectRepository reads the project for existence, deletion and retention
	 * @param packRegistry resolves the project's pack, which declares the session topology
	 * @param sessionTopologies the registered topologies
	 * @param actorKindService parses the staged rules of the kind
	 * @param actorActivityNames publishes the activity gate of a staged edit
	 * @param actorMaintenance rebuilds the actor_day rows after a staged edit is published
	 * @param receiptScanner finds the dirty actors
	 * @param replayInput streams each actor's events into replays
	 * @param sessionReader reads the stored versions an actor's replay is diffed against
	 * @param inserter writes the staged versions durably
	 * @param client the default ClickHouse client, for the staged-write verification
	 * @param mutations removes the orphaned versions of failed attempts before a new one stages
	 * @param objectMapper encodes the rows for the inserter
	 * @param properties the build timing
	 */
	public SessionPublisher(ActorKindRepository actorKindRepository, ActorOpenActorRepository openActorRepository,
		ActorSnapshotService actorSnapshotService, ProjectRepository projectRepository, PackRegistry packRegistry,
		SessionTopologies sessionTopologies, ActorKindService actorKindService, ActorActivityNames actorActivityNames,
		ActorMaintenance actorMaintenance, ActorReceiptScanner receiptScanner, ReplayInput replayInput,
		SessionReader sessionReader, ClickHouseInserter inserter, Client client, ClickHouseMutations mutations,
		ObjectMapper objectMapper, ActorBuildProperties properties, PlatformTransactionManager transactionManager) {
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.actorKindRepository = actorKindRepository;
		this.openActorRepository = openActorRepository;
		this.actorSnapshotService = actorSnapshotService;
		this.projectRepository = projectRepository;
		this.packRegistry = packRegistry;
		this.sessionTopologies = sessionTopologies;
		this.actorKindService = actorKindService;
		this.actorActivityNames = actorActivityNames;
		this.actorMaintenance = actorMaintenance;
		this.receiptScanner = receiptScanner;
		this.replayInput = replayInput;
		this.sessionReader = sessionReader;
		this.inserter = inserter;
		this.client = client;
		this.mutations = mutations;
		this.objectMapper = objectMapper;
		this.properties = properties;
	}

	/**
	 * Publishes one kind under the kind's publication lock. A rival publication of the same kind is not waited for: it
	 * returns {@link PublicationResult.Outcome#BUSY} with nothing written. The receipt watermark is the build time less the
	 * flush allowance and the safety margin, so the publication never reads an event whose insert may still be in flight.
	 * A kind whose watermark would not move publishes nothing.
	 *
	 * @param projectId the project, from the build job
	 * @param actorKind the actor kind
	 * @param publishAt the build time, frozen by the caller so every step of one publication uses the same instant
	 * @return what the publication did; a guard that failed is reported, not thrown
	 * @throws ApiException 404 {@code actor_kind_not_found} when the project has not enabled the kind
	 */
	public PublicationResult publish(UUID projectId, String actorKind, Instant publishAt) {
		return publish(projectId, actorKind, publishAt, true);
	}

	/**
	 * Publishes one kind like {@link #publish(UUID, String, Instant)}, but first checks under the kind's lock whether the
	 * kind still needs its first-touch bindings installed. When it does and the caller has not installed them, nothing is
	 * written and {@link PublicationResult.Outcome#INSTALL_REQUIRED} is returned, so the caller installs outside any lock and
	 * publishes again. A build that cannot take the lock returns {@link PublicationResult.Outcome#BUSY} without ever
	 * installing, so it fences nothing and cannot invalidate the publication that holds the lock.
	 *
	 * @param projectId the project, from the build job
	 * @param actorKind the actor kind
	 * @param publishAt the build time, frozen by the caller
	 * @param firstTouchInstalled whether the caller has installed the first-touch bindings for this attempt
	 * @return what the publication did; a guard that failed is reported, not thrown
	 * @throws ApiException 404 {@code actor_kind_not_found} when the project has not enabled the kind
	 */
	public PublicationResult publish(UUID projectId, String actorKind, Instant publishAt, boolean firstTouchInstalled) {
		return transactionTemplate.execute((status) -> {
			ActorKindRow row = actorKindRepository.findOfProject(projectId, actorKind).orElseThrow(
				() -> new ApiException(HttpStatus.NOT_FOUND, "actor_kind_not_found", "Actor kind not found"));
			if (!actorKindRepository.tryLockPublication(projectId + ":" + actorKind)) {
				return PublicationResult.stopped(PublicationResult.Outcome.BUSY, row.getPublishedRevision());
			}
			if (!firstTouchInstalled && (row.getPendingRules() != null || row.getPublishedRevision() == 0)) {
				return PublicationResult.stopped(PublicationResult.Outcome.INSTALL_REQUIRED, row.getPublishedRevision());
			}
			return publishLocked(projectId, actorKind, publishAt);
		});
	}

	/**
	 * Installs a new kind's activity gate or updates it when a staged edit changes which events count. It runs under
	 * the publication lock, after the kind exists in Postgres. A retry of an unfinished first installation clears any
	 * earlier writes before reusing the initial rules revision.
	 *
	 * @param projectId the project
	 * @param row the kind being published
	 * @param project the project, for its retention
	 */
	private void publishStagedActivity(UUID projectId, ActorKindRow row, ProjectRow project) {
		ActorRules staged = actorKindService.stagedRules(row);
		if (row.isActivityInstallPending()) {
			Map<String, Object> parameters = Map.of("projectId", projectId.toString(), "actorKind", row.getKind());
			if (!client.queryAll("SELECT 1 FROM actor_activity_names" + ACTIVITY_KIND + " LIMIT 1", parameters).isEmpty()) {
				mutations.run("ALTER TABLE actor_activity_names DELETE" + ACTIVITY_KIND, parameters);
			}
		} else if (staged == null
			|| Set.copyOf(staged.activity()).equals(Set.copyOf(actorKindService.publishedRules(row).activity()))) {
			return;
		}
		ActorRules activityRules = staged == null ? actorKindService.publishedRules(row) : staged;
		actorActivityNames.publish(projectId, row.getKind(), row.getRevision(), activityRules);
		actorMaintenance.reconcileActorDay(projectId, row.getKind(), project.getRetentionDays(),
			LocalDate.now(ZoneOffset.UTC));
	}

	/**
	 * Runs one publication while its kind's lock is held by the surrounding transaction.
	 *
	 * @param projectId the project
	 * @param actorKind the actor kind
	 * @param publishAt the build time of the publication
	 * @return what the publication did
	 */
	private PublicationResult publishLocked(UUID projectId, String actorKind, Instant publishAt) {
		ActorKindRow row = actorKindRepository.findOfProject(projectId, actorKind).orElseThrow(
			() -> new ApiException(HttpStatus.NOT_FOUND, "actor_kind_not_found", "Actor kind not found"));
		if (row.isFenced()) {
			return PublicationResult.stopped(PublicationResult.Outcome.FENCED, row.getPublishedRevision());
		}
		ProjectRow project = projectRepository.findById(projectId).orElse(null);
		if (project == null || project.getDeletionRequestedAt() != null) {
			return PublicationResult.stopped(PublicationResult.Outcome.PROJECT_UNAVAILABLE,
				row.getPublishedRevision());
		}
		Instant horizon = receiptScanner.horizonFor(publishAt, row.getReceiptUntil());
		if (row.getReceiptUntil() != null && !horizon.isAfter(row.getReceiptUntil())) {
			return PublicationResult.stopped(PublicationResult.Outcome.NOTHING_TO_PUBLISH,
				row.getPublishedRevision());
		}
		publishStagedActivity(projectId, row, project);
		ProjectPack pack = packRegistry.require(project.getType());
		ActorRules stagedRules = actorKindService.stagedRules(row);
		ActorRules rules = stagedRules != null ? stagedRules : actorKindService.publishedRules(row);
		SessionTopology topology = sessionTopologies.forRules(pack.sessionTopology(), rules);
		int retentionDays = project.getRetentionDays();
		Instant floor = publishAt.minus(Duration.ofDays(retentionDays));
		long newRevision = row.getPublishedRevision() + 1;
		Map<String, Object> guardParameters = Map.of("projectId", projectId.toString(), "actorKind", actorKind,
			"revision", row.getPublishedRevision());
		// Orphans would be counted by the staged-write verification and read as this attempt's own rows.
		if (!client.queryAll(ORPHANS_EXIST, guardParameters).isEmpty()) {
			mutations.run(DELETE_ORPHANS, guardParameters);
		}

		// Staged rules change what every session means, so they replay all retained input rather than only the delta.
		Instant previousHorizon = stagedRules != null ? null : row.getReceiptUntil();
		List<String> dirtyActors = receiptScanner.scan(projectId, actorKind, rules, row.getPublishedRevision(),
			new ActorReceiptScanner.ScanWindow(publishAt, horizon, previousHorizon, retentionDays,
				row.isOpenActorsInitialized()));

		StagedWrites staged = new StagedWrites(projectId, actorKind, row.getEpoch());
		Set<String> openedActors = new HashSet<>();
		Set<String> closedActors = new HashSet<>();
		try {
			for (List<String> batch : SessionReader.readBatches(dirtyActors)) {
				Map<String, List<SessionRow>> storedByActor = sessionReader.newestVersionsOfActors(projectId,
					actorKind, batch);
				for (String actorId : batch) {
					List<SessionInterval> replayed = topology.build(projectId, rules,
						replayInput.replayActor(projectId, actorKind, actorId, rules, floor.toEpochMilli(),
							horizon.toEpochMilli()));
					if (replayed.stream().anyMatch(SessionInterval::isIncomplete)) {
						openedActors.add(actorId);
					} else {
						closedActors.add(actorId);
					}
					SessionDiff.Target target = new SessionDiff.Target(projectId, actorKind, actorId, newRevision,
						retentionDays, publishAt.toEpochMilli());
					staged.add(SessionDiff.diff(target, replayed, storedByActor.getOrDefault(actorId, List.of())));
				}
			}
			staged.flush();
		} catch (WriteRejected rejected) {
			return PublicationResult.stopped(rejected.outcome, row.getPublishedRevision());
		}
		verifyStagedWrites(projectId, actorKind, newRevision, staged);

		boolean advanced = actorSnapshotService.advancePublication(new ActorSnapshotService.Advance(projectId,
			actorKind, row.getEpoch(), row.getRevision(), row.getPublishedRevision(), row.getReceiptUntil(),
			newRevision, horizon, publishAt, floor));
		if (!advanced) {
			return PublicationResult.stopped(PublicationResult.Outcome.REVISION_CHANGED, row.getPublishedRevision());
		}
		updateOpenActors(projectId, actorKind, openedActors, closedActors);
		return new PublicationResult(PublicationResult.Outcome.PUBLISHED, newRevision, dirtyActors.size(),
			staged.rowsWritten, Set.copyOf(staged.touchedDays));
	}

	/**
	 * Applies the open or pending actor changes of the replayed actors to Postgres. Runs after the published revision
	 * advanced and in the same transaction, so a failed or lost publication leaves the previous set untouched.
	 *
	 * @param projectId the project
	 * @param actorKind the actor kind
	 * @param openedActors the replayed actors whose new sessions are open or pending
	 * @param closedActors the replayed actors whose new sessions are all closed
	 */
	private void updateOpenActors(UUID projectId, String actorKind, Set<String> openedActors, Set<String> closedActors) {
		List<String> opened = new ArrayList<>(openedActors);
		for (int start = 0; start < opened.size(); start += OPEN_ACTORS_PER_WRITE) {
			List<String> chunk = opened.subList(start, Math.min(start + OPEN_ACTORS_PER_WRITE, opened.size()));
			openActorRepository.addOpen(projectId, actorKind, chunk.toArray(String[]::new));
		}
		List<String> closed = new ArrayList<>(closedActors);
		for (int start = 0; start < closed.size(); start += OPEN_ACTORS_PER_WRITE) {
			List<String> chunk = closed.subList(start, Math.min(start + OPEN_ACTORS_PER_WRITE, closed.size()));
			openActorRepository.removeOpen(projectId, actorKind, chunk.toArray(String[]::new));
		}
	}

	/**
	 * Re-reads the guards before a write, so a project deleted, fenced or moved to another epoch during the replay stops
	 * the publication before it writes more rows.
	 *
	 * @param projectId the project
	 * @param actorKind the actor kind
	 * @param epoch the epoch the publication started under
	 * @throws WriteRejected when the project is gone or deletion was requested, or the kind is fenced or moved on
	 */
	private void verifyWritable(UUID projectId, String actorKind, long epoch) {
		ProjectRow project = projectRepository.findById(projectId).orElse(null);
		if (project == null || project.getDeletionRequestedAt() != null) {
			throw new WriteRejected(PublicationResult.Outcome.PROJECT_UNAVAILABLE);
		}
		ActorKindRow row = actorKindRepository.findOfProject(projectId, actorKind).orElseThrow(
			() -> new WriteRejected(PublicationResult.Outcome.PROJECT_UNAVAILABLE));
		if (row.isFenced()) {
			throw new WriteRejected(PublicationResult.Outcome.FENCED);
		}
		if (row.getEpoch() != epoch) {
			throw new WriteRejected(PublicationResult.Outcome.EPOCH_CHANGED);
		}
	}

	/**
	 * Checks that the staged rows at the new revision are exactly what was written: the same row count, the same number of
	 * tombstones, the same actors and the same latest end. A mismatch fails the publication, which leaves the rows
	 * invisible for cleanup.
	 *
	 * @param projectId the project
	 * @param actorKind the actor kind
	 * @param revision the revision the rows were staged at
	 * @param staged what the publication wrote
	 * @throws IllegalStateException when the stored rows differ from what was written
	 */
	private void verifyStagedWrites(UUID projectId, String actorKind, long revision, StagedWrites staged) {
		List<GenericRecord> totals = client.queryAll(REVISION_TOTALS, Map.of("projectId", projectId.toString(),
			"actorKind", actorKind, "revision", revision));
		GenericRecord total = totals.getFirst();
		boolean matches = total.getLong("row_count") == staged.rowsWritten
			&& total.getLong("tombstone_count") == staged.tombstonesWritten
			&& total.getLong("actor_count") == staged.actorIds.size()
			&& (staged.rowsWritten == 0 || total.getLong("max_end_ms") == staged.maxEndMillis);
		if (!matches) {
			throw new IllegalStateException("staged session rows at revision " + revision + " do not match what was written");
		}
	}

	/**
	 * Holds the rows of a publication until they are written in insert-sized batches, and tracks what the verification and
	 * the caller need: the row count, the latest end and the UTC days the rows touch.
	 */
	private final class StagedWrites {

		private final UUID projectId;
		private final String actorKind;
		private final long epoch;
		private final List<SessionRow> pending = new ArrayList<>();
		private final Set<LocalDate> touchedDays = new TreeSet<>();
		private final Set<String> actorIds = new TreeSet<>();
		private long rowsWritten;
		private long tombstonesWritten;
		private long maxEndMillis = Long.MIN_VALUE;
		private int batchIndex;

		StagedWrites(UUID projectId, String actorKind, long epoch) {
			this.projectId = projectId;
			this.actorKind = actorKind;
			this.epoch = epoch;
		}

		void add(List<SessionRow> rows) {
			for (SessionRow row : rows) {
				pending.add(row);
				touchedDays.add(Instant.ofEpochMilli(row.startAt()).atZone(ZoneOffset.UTC).toLocalDate());
				maxEndMillis = Math.max(maxEndMillis, row.endAt());
			}
			if (pending.size() >= ROWS_PER_INSERT) {
				flush();
			}
		}

		void flush() {
			if (pending.isEmpty()) {
				return;
			}
			verifyWritable(projectId, actorKind, epoch);
			for (SessionRow row : pending) {
				actorIds.add(row.actorId());
				if (row.superseded()) {
					tombstonesWritten++;
				}
			}
			inserter.insertDurably(TABLE, encode(pending), "actor-sessions:" + projectId + ":" + actorKind + ":"
				+ batchIndex++);
			rowsWritten += pending.size();
			pending.clear();
		}

		private byte[] encode(List<SessionRow> rows) {
			StringBuilder body = new StringBuilder();
			for (SessionRow row : rows) {
				body.append(objectMapper.writeValueAsString(toJson(row))).append('\n');
			}
			return body.toString().getBytes(StandardCharsets.UTF_8);
		}
	}

	private static Map<String, Object> toJson(SessionRow row) {
		Map<String, Object> json = new LinkedHashMap<>();
		json.put("project_id", row.projectId().toString());
		json.put("actor_kind", row.actorKind());
		json.put("actor_id", row.actorId());
		json.put("stream_id", row.streamId());
		json.put("scope", row.scope().wireValue());
		json.put("partition_key", row.partitionKey());
		json.put("publish_revision", row.publishRevision());
		json.put("superseded", row.superseded() ? 1 : 0);
		json.put("started_at", timestamp(row.startAt()));
		json.put("ended_at", timestamp(row.endAt()));
		json.put("written_at", timestamp(row.writtenAt()));
		json.put("connected_ranges", ranges(row.connectedRanges()));
		json.put("active_ranges", ranges(row.activeRanges()));
		json.put("active_ms", row.activeMs());
		json.put("close_reason", row.closeReason().wireValue());
		json.put("left_censored", row.leftCensored() ? 1 : 0);
		json.put("estimated", row.estimated() ? 1 : 0);
		json.put("incomplete", row.incomplete() ? 1 : 0);
		json.put("context", row.context());
		json.put("retention_days", row.retentionDays());
		return json;
	}

	private static String timestamp(long epochMillis) {
		return ClickHouseTimestamps.FORMATTER.format(Instant.ofEpochMilli(epochMillis));
	}

	private static List<List<Long>> ranges(List<TimeRanges.Range> ranges) {
		return ranges.stream().map((range) -> List.of(range.start(), range.end())).toList();
	}

	/**
	 * Thrown inside a publication when a guard fails before a write. It is caught in {@link #publish} and reported as the
	 * outcome, so no partial state escapes as an exception.
	 */
	private static final class WriteRejected extends RuntimeException {

		private static final long serialVersionUID = 1L;
		private final transient PublicationResult.Outcome outcome;

		WriteRejected(PublicationResult.Outcome outcome) {
			super(outcome.name(), null, false, false);
			this.outcome = outcome;
		}
	}

	/**
	 * What one publication did.
	 *
	 * @param outcome whether the revision was published and, if not, which guard stopped it
	 * @param publishedRevision the published revision after the call
	 * @param actorsReplayed how many dirty actors were replayed
	 * @param rowsWritten how many versions and tombstones were staged
	 * @param touchedDays the UTC days whose rows were written or tombstoned, so the day rollups can be refreshed
	 */
	public record PublicationResult(Outcome outcome, long publishedRevision, int actorsReplayed, long rowsWritten,
		Set<LocalDate> touchedDays) {

		/**
		 * Builds the result of a publication that stopped before it published.
		 *
		 * @param outcome why it stopped
		 * @param publishedRevision the revision readers still see
		 * @return the result, with nothing written
		 */
		static PublicationResult stopped(Outcome outcome, long publishedRevision) {
			return new PublicationResult(outcome, publishedRevision, 0, 0, Set.of());
		}

		/**
		 * What a publication ended with.
		 */
		public enum Outcome {
			PUBLISHED,
			NOTHING_TO_PUBLISH,
			BUSY,
			PROJECT_UNAVAILABLE,
			FENCED,
			EPOCH_CHANGED,
			REVISION_CHANGED,
			INSTALL_REQUIRED
		}
	}
}

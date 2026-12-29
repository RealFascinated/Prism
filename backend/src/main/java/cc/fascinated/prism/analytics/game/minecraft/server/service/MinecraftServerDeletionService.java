package cc.fascinated.prism.analytics.game.minecraft.server.service;

import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorMaintenance;
import cc.fascinated.prism.analytics.clickhouse.maintenance.MetricDataMaintenance;
import cc.fascinated.prism.analytics.game.minecraft.MinecraftProjects;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerDeletionStage;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerRow;
import cc.fascinated.prism.analytics.game.minecraft.vote.service.MinecraftVoteSiteService;
import cc.fascinated.prism.common.exception.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Runs the stages of a server deletion, one unit at a time, and stores the progress after each unit. A crash or a failed
 * unit leaves the stage and unit count on the row, so the next run continues where this one stopped; every unit is safe
 * to repeat.
 * <p>
 * Ingest refuses the server before the job starts, so the only rows left to remove are the ones a request accepted
 * before the refusal. The drain stage waits until those requests are stored.
 * <p>
 * Once the events are gone the player kind is republished, because a publication replays only the actors with new events
 * and would keep the sessions of the deleted server otherwise.
 */
@Service
public class MinecraftServerDeletionService {

	/**
	 * How long a request that passed the tombstone check may take to reach the ingest commit log.
	 */
	static final Duration INGEST_DRAIN_WINDOW = Duration.ofMinutes(1);

	/** The metric label and event property that name the server. */
	static final String SERVER_KEY = "server";

	private static final String DELETION_FAILED = "deletion_failed";

	private final MinecraftServerDeletionStore store;
	private final MinecraftServerEventMaintenance eventMaintenance;
	private final MetricDataMaintenance metricMaintenance;
	private final MinecraftVoteSiteService voteSiteService;
	private final ActorKindService actorKindService;
	private final ActorMaintenance actorMaintenance;
	private final Clock clock;

	public MinecraftServerDeletionService(MinecraftServerDeletionStore store,
		MinecraftServerEventMaintenance eventMaintenance, MetricDataMaintenance metricMaintenance,
		MinecraftVoteSiteService voteSiteService, ActorKindService actorKindService,
		ActorMaintenance actorMaintenance, Clock clock) {
		this.store = store;
		this.eventMaintenance = eventMaintenance;
		this.metricMaintenance = metricMaintenance;
		this.voteSiteService = voteSiteService;
		this.actorKindService = actorKindService;
		this.actorMaintenance = actorMaintenance;
		this.clock = clock;
	}

	/**
	 * Runs the job as far as it can go now. A failed unit records its error and rethrows, so the scheduler retries the job
	 * later from the stored progress.
	 *
	 * @param projectId the project
	 * @param serverId the server being deleted
	 * @param jobId the job that owns the deletion
	 * @return how long to wait before running again while the drain window is open, or empty when the job is finished or
	 *         no longer owns the deletion
	 * @throws RuntimeException the error of the unit that failed, after it was recorded
	 */
	public Optional<Duration> run(UUID projectId, UUID serverId, UUID jobId) {
		try {
			return advance(projectId, serverId, jobId);
		} catch (RuntimeException exception) {
			store.recordFailure(projectId, serverId, jobId, errorCodeOf(exception));
			throw exception;
		}
	}

	private Optional<Duration> advance(UUID projectId, UUID serverId, UUID jobId) {
		while (true) {
			Optional<MinecraftServerRow> found = store.findRunningDeletion(projectId, serverId, jobId);
			if (found.isEmpty()) {
				return Optional.empty();
			}
			MinecraftServerRow row = found.get();
			MinecraftServerDeletionStage stage = row.getDeletionStage();
			int unitCount = unitCount(stage);
			for (int index = row.getCompletedUnits(); index < unitCount; index++) {
				Optional<Duration> wait = runUnit(row, stage, index);
				if (wait.isPresent()) {
					return wait;
				}
				if (!store.saveProgress(projectId, serverId, jobId, stage, index + 1, unitCount)) {
					return Optional.empty();
				}
			}
			MinecraftServerDeletionStage next = stage.next();
			if (next == null) {
				store.complete(projectId, serverId, jobId, clock.instant());
				return Optional.empty();
			}
			if (!store.saveProgress(projectId, serverId, jobId, next, 0, unitCount(next))) {
				return Optional.empty();
			}
		}
	}

	private Optional<Duration> runUnit(MinecraftServerRow row, MinecraftServerDeletionStage stage, int index) {
		UUID projectId = row.getId().projectId();
		UUID serverId = row.getId().id();
		String serverValue = serverId.toString();
		switch (stage) {
			case DRAINING_INGEST -> {
				Duration remaining = Duration.between(clock.instant(), row.getDeletionRequestedAt().plus(INGEST_DRAIN_WINDOW));
				if (remaining.isPositive()) {
					return Optional.of(remaining);
				}
				actorMaintenance.awaitDrain(row.getDeletionRequestedAt());
			}
			case DELETING_EVENTS -> {
				if (index == 0) {
					eventMaintenance.deleteEvents(projectId, serverId);
					actorKindService.republish(projectId, MinecraftProjects.PLAYER_KIND);
				} else {
					voteSiteService.deleteOfReporter(projectId, serverId);
				}
			}
			case DELETING_METRICS -> {
				List<String> pointTables = MetricDataMaintenance.pointTables();
				if (index < pointTables.size()) {
					metricMaintenance.deleteSeriesPoints(projectId, SERVER_KEY, serverValue, pointTables.get(index));
				} else {
					requireNone(metricMaintenance.countSeriesPoints(projectId, SERVER_KEY, serverValue), "metric points");
				}
			}
			case DELETING_SERIES -> {
				if (index == 0) {
					metricMaintenance.deleteSeries(projectId, SERVER_KEY, serverValue);
				} else {
					requireNone(eventMaintenance.countEvents(projectId, serverId), "events");
					requireNone(metricMaintenance.countSeries(projectId, SERVER_KEY, serverValue), "metric series");
				}
			}
		}
		return Optional.empty();
	}

	/**
	 * Returns how many units a stage has. The metric stage verifies its points last, and the series stage verifies the
	 * events and series after deleting the series.
	 *
	 * @param stage the stage
	 * @return the number of units
	 */
	static int unitCount(MinecraftServerDeletionStage stage) {
		return switch (stage) {
			case DRAINING_INGEST -> 1;
			case DELETING_EVENTS -> 2;
			case DELETING_METRICS -> MetricDataMaintenance.pointTables().size() + 1;
			case DELETING_SERIES -> 2;
		};
	}

	/**
	 * Fails the unit when a verification still finds rows, so the job retries the stage instead of completing.
	 *
	 * @param remaining the rows found
	 * @param what the kind of rows, for the error message
	 * @throws IllegalStateException when any row remains
	 */
	private static void requireNone(long remaining, String what) {
		if (remaining != 0) {
			throw new IllegalStateException(remaining + " " + what + " remain after the deletion");
		}
	}

	private static String errorCodeOf(RuntimeException exception) {
		return exception instanceof ApiException apiException ? apiException.getCode() : DELETION_FAILED;
	}
}

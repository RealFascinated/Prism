package cc.fascinated.prism.analytics.actor.service.maintenance;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.engine.KindHeads;
import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.analytics.ingest.commit.IngestGroupLog;
import cc.fascinated.prism.analytics.ingest.commit.IngestGroupWriter;
import cc.fascinated.prism.common.exception.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Fences a project's actor data while a mutation rewrites its stored events. The fence is the {@code fenced} flag of
 * every kind, written in Postgres so every instance sees it, and each change of it bumps the epoch, so a publication that
 * read the old epoch is rejected. Ingest checks the flag before it writes; a batch that passed the check before the fence
 * is waited for by {@link #fence}.
 * <p>
 * Every step is idempotent, so a retried mutation fences again and continues where it stopped.
 */
@Service
public class ActorMaintenance {

	private static final Duration CHECK_INTERVAL = Duration.ofMillis(200);
	private static final Duration LONGEST_WAIT = Duration.ofMinutes(10);

	private final ActorKindRepository actorKindRepository;
	private final ActorBuildProperties properties;
	private final KindHeads heads;
	private final IngestGroupLog groupLog;
	private final IngestGroupWriter groupWriter;
	private final TransactionTemplate transactionTemplate;
	private final Clock clock;

	/**
	 * Creates the service.
	 *
	 * @param actorKindRepository reads and writes the fence and the staged rules of each kind
	 * @param properties the flush allowance, which is how long an accepted write may take to reach ClickHouse
	 * @param heads tells whether a job of the engine still reads the project
	 * @param groupLog tells which accepted events are not stored yet
	 * @param groupWriter stores the ones nobody is storing any more
	 * @param transactionManager runs each fence change in its own short transaction, so the wait is not held open
	 * @param clock the time the drain is measured from
	 */
	public ActorMaintenance(ActorKindRepository actorKindRepository, ActorBuildProperties properties,
		KindHeads heads, IngestGroupLog groupLog, IngestGroupWriter groupWriter,
		PlatformTransactionManager transactionManager, Clock clock) {
		this.actorKindRepository = actorKindRepository;
		this.properties = properties;
		this.heads = heads;
		this.groupLog = groupLog;
		this.groupWriter = groupWriter;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	/**
	 * Rejects an ingest batch while its project is fenced.
	 *
	 * @param projectId the project receiving the batch
	 * @throws ApiException 503 {@code project_maintenance} while a mutation holds the project's fence
	 */
	public void requireOpen(UUID projectId) {
		if (actorKindRepository.existsByProjectIdAndFencedTrue(projectId)) {
			throw projectMaintenance();
		}
	}

	/**
	 * The error a write to a fenced project is refused with.
	 *
	 * @return 503 {@code project_maintenance}
	 */
	public static ApiException projectMaintenance() {
		return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "project_maintenance",
			"Events are paused while this project's data is updated. Retry shortly.");
	}

	/**
	 * Fences every kind of a project, then waits for the writes that passed the check before the fence to reach
	 * ClickHouse. The fence is committed before the wait, so a crash after it leaves the project fenced for the retry.
	 *
	 * @param projectId the project
	 */
	public void fence(UUID projectId) {
		fence(projectId, clock.instant());
	}

	/**
	 * Fences every kind of a project whose writes already stopped being accepted at {@code writesStoppedAt}, then waits
	 * only for what is left of the drain since that moment. A project deletion fences from its request, after which
	 * ingest rejects the project, so a deletion that runs at {@link #drainedAt} or later waits for nothing and holds no
	 * scheduler thread. A compaction or rebuild of the project that is running ends first too, because it still writes.
	 *
	 * @param projectId the project
	 * @param writesStoppedAt the moment the project stopped accepting writes
	 * @throws IllegalStateException when the project is still being written to after a long wait, so the caller retries
	 */
	public void fence(UUID projectId, Instant writesStoppedAt) {
		transactionTemplate.executeWithoutResult((status) -> actorKindRepository.fenceProject(projectId));
		awaitDrain(writesStoppedAt);
		waitUntil(() -> !heads.isJobRunning(projectId));
	}

	/**
	 * Waits until every write accepted before {@code since} has been stored. By {@link #drainedAt} they are all in the
	 * commit log or stored, and a group that stays in the log, because its insert failed or its backend died, is stored
	 * here: left there, it would bring rows back after they were deleted.
	 *
	 * @param since the moment whose earlier writes must be stored
	 * @throws IllegalStateException when a group is still not stored after a long wait
	 * @throws ApiException 503 when ClickHouse cannot take a group now
	 */
	public void awaitDrain(Instant since) {
		Duration remaining = Duration.between(clock.instant(), drainedAt(since));
		if (remaining.isPositive()) {
			sleep(remaining);
		}
		long last = groupLog.lastGroup();
		waitUntil(() -> {
			groupWriter.finishAbandoned();
			return groupLog.frontier().group() >= last;
		});
	}

	/**
	 * The moment every write accepted before {@code writesStoppedAt} is in the commit log, stored or refused. A write that
	 * was accepted but is not in the log yet waits at most the longest time in the ingest queue, which the flush allowance
	 * must cover.
	 *
	 * @param writesStoppedAt the moment the project stopped accepting writes
	 * @return the end of the drain
	 */
	public Instant drainedAt(Instant writesStoppedAt) {
		return writesStoppedAt.plus(properties.asyncFlushAllowance());
	}

	/**
	 * Lifts the fence of a project, bumping the epoch so publications that started under the fence are rejected.
	 *
	 * @param projectId the project
	 */
	public void unfence(UUID projectId) {
		transactionTemplate.executeWithoutResult((status) -> actorKindRepository.unfenceProject(projectId));
	}

	/**
	 * Stages a rebuild of every kind of a project at its current rules. A staged revision replays all retained input when
	 * it is published, so it is how a retention change reaches the session versions. A kind with an edit already waiting
	 * is left alone, because that edit's publication replays everything too.
	 *
	 * @param projectId the project
	 * @throws IllegalStateException when a kind's revision changed since it was read, so the caller retries
	 */
	public void stageRebuild(UUID projectId) {
		transactionTemplate.executeWithoutResult((status) -> {
			for (ActorKindRow kind : actorKindRepository.findAllOfProject(projectId)) {
				if (kind.getPendingRules() != null) {
					continue;
				}
				int staged = actorKindRepository.stagePendingRules(projectId, kind.getKind(), kind.getRevision(),
					kind.getRules());
				if (staged != 1) {
					throw new IllegalStateException("Actor kind " + kind.getKind() + " changed while its rebuild was staged");
				}
			}
		});
	}

	private void waitUntil(BooleanSupplier done) {
		Instant deadline = clock.instant().plus(LONGEST_WAIT);
		while (!done.getAsBoolean()) {
			if (clock.instant().isAfter(deadline)) {
				throw new IllegalStateException("The project is still being written to after " + LONGEST_WAIT);
			}
			sleep(CHECK_INTERVAL);
		}
	}

	private static void sleep(Duration duration) {
		try {
			Thread.sleep(duration);
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while waiting for ingest to drain", exception);
		}
	}
}

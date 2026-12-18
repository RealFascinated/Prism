package cc.fascinated.prism.analytics.actor.service.maintenance;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseProperties;
import cc.fascinated.prism.common.exception.ApiException;
import com.clickhouse.client.api.Client;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Fences a project's actor data while a mutation rewrites its stored events, and reconciles the derived {@code actor_day}
 * rows afterwards. The fence is the {@code fenced} flag of every kind, written in Postgres so every instance sees it, and
 * each change of it bumps the epoch, so a publication that read the old epoch is rejected. Ingest checks the flag before
 * it writes; a batch that passed the check before the fence is waited for by {@link #fence}.
 * <p>
 * Every step is idempotent, so a retried mutation fences again and continues where it stopped.
 */
@Service
public class ActorMaintenance {

	private static final String ACTOR_DAY_DELETE_MONTH = "ALTER TABLE actor_day DELETE WHERE project_id = {projectId:UUID} "
		+ "AND actor_kind = {actorKind:String} AND toYYYYMM(day) = {month:UInt32}";
	private static final String ACTOR_DAY_DELETE_EXPIRED = "ALTER TABLE actor_day DELETE WHERE project_id = {projectId:UUID} "
		+ "AND actor_kind = {actorKind:String} "
		+ "AND day + toIntervalDay(least(retention_days, {retentionDays:UInt16})) <= {today:Date}";

	private final ActorKindRepository actorKindRepository;
	private final ActorBuildProperties properties;
	private final ClickHouseProperties clickHouseProperties;
	private final ActorDayBackfillService actorDayBackfillService;
	private final Client client;
	private final TransactionTemplate transactionTemplate;
	private final Clock clock;

	/**
	 * Creates the service.
	 *
	 * @param actorKindRepository reads and writes the fence and the staged rules of each kind
	 * @param properties the flush allowance, which is how long an accepted write may take to reach ClickHouse
	 * @param clickHouseProperties the ClickHouse async insert buffer, which holds an accepted write up to its busy timeout
	 * @param actorDayBackfillService rebuilds one month of {@code actor_day} from the raw events
	 * @param client the default ClickHouse client, which runs the {@code actor_day} deletions
	 * @param transactionManager runs each fence change in its own short transaction, so the wait is not held open
	 * @param clock the time the drain is measured from
	 */
	public ActorMaintenance(ActorKindRepository actorKindRepository, ActorBuildProperties properties,
		ClickHouseProperties clickHouseProperties, ActorDayBackfillService actorDayBackfillService, Client client,
		PlatformTransactionManager transactionManager, Clock clock) {
		this.actorKindRepository = actorKindRepository;
		this.properties = properties;
		this.clickHouseProperties = clickHouseProperties;
		this.actorDayBackfillService = actorDayBackfillService;
		this.client = client;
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
	 * Tells whether a project's actor data is fenced by a mutation or an install that has not finished.
	 *
	 * @param projectId the project
	 * @return {@code true} while the project is fenced
	 */
	public boolean isFenced(UUID projectId) {
		return actorKindRepository.existsByProjectIdAndFencedTrue(projectId);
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
	 * scheduler thread.
	 *
	 * @param projectId the project
	 * @param writesStoppedAt the moment the project stopped accepting writes
	 */
	public void fence(UUID projectId, Instant writesStoppedAt) {
		transactionTemplate.executeWithoutResult((status) -> actorKindRepository.fenceProject(projectId));
		Duration remaining = Duration.between(clock.instant(), drainedAt(writesStoppedAt));
		if (remaining.isPositive()) {
			sleep(remaining);
		}
	}

	/**
	 * The moment every write accepted before {@code writesStoppedAt} has left ClickHouse's async insert buffer. An
	 * accepted write can sit in that buffer for the full busy timeout, so the drain is never shorter than it, even when
	 * the flush allowance is configured lower.
	 *
	 * @param writesStoppedAt the moment the project stopped accepting writes
	 * @return the end of the drain
	 */
	public Instant drainedAt(Instant writesStoppedAt) {
		Duration flushAllowance = properties.asyncFlushAllowance();
		Duration busyTimeout = clickHouseProperties.asyncInsertBusyTimeout();
		return writesStoppedAt.plus(flushAllowance.compareTo(busyTimeout) >= 0 ? flushAllowance : busyTimeout);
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

	/**
	 * Reconciles {@code actor_day} for a project after its retention changed. Rows that the retention no longer keeps are
	 * deleted, then every retained month of every kind is rebuilt from the raw events. The deletions and rebuilds touch
	 * only this project's rows, and only the month partitions it keeps.
	 *
	 * @param projectId the project, fenced by the caller
	 * @param retentionDays the project's new retention
	 * @param today the UTC day the retention is measured from
	 */
	public void reconcileActorDay(UUID projectId, int retentionDays, LocalDate today) {
		for (ActorKindRow kind : actorKindRepository.findAllOfProject(projectId)) {
			Map<String, Object> parameters = new HashMap<>();
			parameters.put("projectId", projectId.toString());
			parameters.put("actorKind", kind.getKind());
			parameters.put("retentionDays", retentionDays);
			parameters.put("today", today.toString());
			client.execute(ACTOR_DAY_DELETE_EXPIRED, parameters).join();
			for (YearMonth month : ActorDayBackfillService.retainedMonths(retentionDays, today)) {
				parameters.put("month", month.getYear() * 100 + month.getMonthValue());
				client.execute(ACTOR_DAY_DELETE_MONTH, parameters).join();
				actorDayBackfillService.backfillUnit(projectId, kind.getKind(), month, today);
			}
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

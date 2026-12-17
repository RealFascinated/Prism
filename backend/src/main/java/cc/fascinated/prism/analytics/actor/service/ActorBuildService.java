package cc.fascinated.prism.analytics.actor.service;

import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.analytics.actor.service.maintenance.FirstTouchMaintenance;
import cc.fascinated.prism.analytics.actor.service.maintenance.VersionCleanup;
import cc.fascinated.prism.analytics.actor.service.session.SessionPublisher;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs the actor build for a batch of kinds. A kind with a staged rules change first has its first-touch bindings
 * installed by {@link FirstTouchMaintenance}, so the new revision is never activated against missing bindings. Each kind
 * is then published by {@link SessionPublisher} and has its old versions cleaned up by {@link VersionCleanup}. A kind
 * that fails is logged and skipped, so one broken kind never holds up the others in the same run; a kind whose install
 * failed stays staged and is retried by the next run.
 */
@Service
public class ActorBuildService {

	private static final Logger LOGGER = LoggerFactory.getLogger(ActorBuildService.class);

	/** The most kinds one run publishes, which bounds how long a single run holds the scheduler. */
	public static final int KINDS_PER_RUN = 8;

	private final ActorKindRepository actorKindRepository;
	private final SessionPublisher sessionPublisher;
	private final FirstTouchMaintenance firstTouchMaintenance;
	private final VersionCleanup versionCleanup;
	private final Clock clock;
	private final TransactionTemplate transactionTemplate;

	/**
	 * Creates the service.
	 *
	 * @param actorKindRepository lists the kinds due for a build and reads their published revision
	 * @param sessionPublisher publishes one kind's session versions
	 * @param firstTouchMaintenance installs the first-touch bindings of a kind before its staged rules are activated
	 * @param versionCleanup removes the versions a publication left behind
	 * @param clock the build time source
	 * @param transactionManager records the attempts of a run in one short transaction, before any publication
	 */
	public ActorBuildService(ActorKindRepository actorKindRepository, SessionPublisher sessionPublisher,
		FirstTouchMaintenance firstTouchMaintenance, VersionCleanup versionCleanup, Clock clock,
		PlatformTransactionManager transactionManager) {
		this.actorKindRepository = actorKindRepository;
		this.sessionPublisher = sessionPublisher;
		this.firstTouchMaintenance = firstTouchMaintenance;
		this.versionCleanup = versionCleanup;
		this.clock = clock;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
	}

	/**
	 * Publishes the next batch of kinds. The build time is frozen once for the batch, so every kind in it is published
	 * against the same watermark.
	 *
	 * @param kindLimit the most kinds this run publishes
	 * @return the outcome of each kind attempted, in the order they were built
	 */
	public List<KindBuild> runBatch(int kindLimit) {
		Instant publishAt = clock.instant();
		List<ActorKindRow> candidates = actorKindRepository.findBuildCandidates(PageRequest.of(0, kindLimit));
		transactionTemplate.executeWithoutResult((status) -> {
			for (ActorKindRow candidate : candidates) {
				actorKindRepository.markAttempted(candidate.getProjectId(), candidate.getKind(), publishAt);
			}
		});
		List<KindBuild> builds = new ArrayList<>(candidates.size());
		for (ActorKindRow candidate : candidates) {
			builds.add(buildKind(candidate, publishAt));
		}
		return builds;
	}

	/**
	 * Publishes a kind, then cleans its versions up. The publisher decides under the kind's lock whether the first-touch
	 * bindings must be installed first (rules waiting, or never published); only then does this build install them, outside
	 * any lock, and publish again. A build that cannot take the lock is BUSY and touches no shared state. The install must
	 * succeed: a failure skips the publication, so the staged rules stay waiting and the next run retries. A failure is
	 * caught here and reported in the result.
	 *
	 * @param kind the kind to publish, as read at the start of the batch
	 * @param publishAt the frozen build time of the batch
	 * @return the outcome of the kind
	 */
	private KindBuild buildKind(ActorKindRow kind, Instant publishAt) {
		UUID projectId = kind.getProjectId();
		String kindName = kind.getKind();
		Duration lag = kind.getReceiptUntil() == null ? null : Duration.between(kind.getReceiptUntil(), publishAt);
		try {
			SessionPublisher.PublicationResult result = sessionPublisher.publish(projectId, kindName, publishAt, false);
			if (result.outcome() == SessionPublisher.PublicationResult.Outcome.INSTALL_REQUIRED) {
				firstTouchMaintenance.install(projectId);
				result = sessionPublisher.publish(projectId, kindName, publishAt, true);
			}
			if (result.outcome() != SessionPublisher.PublicationResult.Outcome.BUSY) {
				transactionTemplate.executeWithoutResult((status) -> {
					if (actorKindRepository.tryLockPublication(projectId + ":" + kindName)) {
						versionCleanup.cleanup(projectId, kindName, () -> publishedRevision(projectId, kindName), clock.instant());
					}
				});
			}
			KindBuild build = new KindBuild(projectId, kindName, result.outcome(), result.publishedRevision(),
				result.actorsReplayed(), result.rowsWritten(), lag, false);
			logBuild(build);
			return build;
		} catch (RuntimeException exception) {
			LOGGER.warn("Actor kind {} of project {} failed to build; other kinds continue", kindName, projectId,
				exception);
			return new KindBuild(projectId, kindName, null, 0, 0, 0, lag, true);
		}
	}

	/**
	 * Reads the published revision of a kind. Cleanup calls it before every batch, so it must see the current value.
	 *
	 * @param projectId the project
	 * @param kindName the kind
	 * @return the published revision
	 * @throws IllegalStateException when the kind no longer exists, so cleanup never acts on a guessed revision
	 */
	private long publishedRevision(UUID projectId, String kindName) {
		return actorKindRepository.findOfProject(projectId, kindName)
			.map(ActorKindRow::getPublishedRevision)
			.orElseThrow(() -> new IllegalStateException("Actor kind " + kindName + " no longer exists"));
	}

	/**
	 * Writes the build diagnostics. A publication is logged at INFO with its lag and quality counts; the stopped outcomes
	 * are routine and logged at DEBUG.
	 *
	 * @param build the outcome to log
	 */
	private static void logBuild(KindBuild build) {
		if (build.outcome() != SessionPublisher.PublicationResult.Outcome.PUBLISHED) {
			LOGGER.debug("Actor kind {} of project {} did not publish: {}", build.kind(), build.projectId(),
				build.outcome());
			return;
		}
		LOGGER.info("Published actor kind {} of project {} at revision {}: {} actors replayed, {} rows written, lag {}",
			build.kind(), build.projectId(), build.publishedRevision(), build.actorsReplayed(), build.rowsWritten(),
			build.lag());
	}

	/**
	 * The outcome of building one kind in a batch.
	 *
	 * @param projectId the project
	 * @param kind the actor kind
	 * @param outcome why the publication stopped or that it published; {@code null} when it failed
	 * @param publishedRevision the published revision after the build
	 * @param actorsReplayed how many dirty actors were replayed
	 * @param rowsWritten how many session versions and tombstones were written
	 * @param lag how far the kind's receipt watermark trailed the build time before the build, or {@code null} for a
	 *            kind never built
	 * @param failed whether the build threw and was skipped
	 */
	public record KindBuild(UUID projectId, String kind, SessionPublisher.PublicationResult.Outcome outcome,
		long publishedRevision, int actorsReplayed, long rowsWritten, Duration lag, boolean failed) {
	}
}

package cc.fascinated.prism.analytics.actor.service;

import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository.BuildCandidate;
import cc.fascinated.prism.analytics.actor.repository.ActorOpenActorRepository;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorReceiptScanner;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorReceiptScanner.ChangeTarget;
import cc.fascinated.prism.analytics.actor.service.maintenance.FirstTouchMaintenance;
import cc.fascinated.prism.analytics.actor.service.maintenance.VersionCleanup;
import cc.fascinated.prism.analytics.actor.service.session.SessionPublisher;
import cc.fascinated.prism.analytics.actor.service.session.SessionReader;
import cc.fascinated.prism.common.persistence.AdvisoryLocks;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
	private final ActorOpenActorRepository openActorRepository;
	private final SessionPublisher sessionPublisher;
	private final FirstTouchMaintenance firstTouchMaintenance;
	private final VersionCleanup versionCleanup;
	private final ActorReceiptScanner receiptScanner;
	private final SessionReader sessionReader;
	private final Clock clock;
	private final TransactionTemplate transactionTemplate;
	private final AdvisoryLocks advisoryLocks;

	/**
	 * Creates the service.
	 *
	 * @param actorKindRepository lists the kinds due for a build and reads their published revision
	 * @param openActorRepository finds kinds with open actors so an idle precheck never skips them
	 * @param sessionPublisher publishes one kind's session versions
	 * @param firstTouchMaintenance installs the first-touch bindings of a kind before its staged rules are activated
	 * @param versionCleanup removes the versions a publication left behind
	 * @param receiptScanner checks the receipt table for pending changes and computes the watermark
	 * @param sessionReader probes whether a NONE kind still has stored versions to clean up
	 * @param clock the build time source
	 * @param transactionManager records the attempts of a run in one short transaction, before any publication
	 * @param advisoryLocks takes the kind's publication lock before version cleanup
	 */
	public ActorBuildService(ActorKindRepository actorKindRepository, ActorOpenActorRepository openActorRepository,
		SessionPublisher sessionPublisher, FirstTouchMaintenance firstTouchMaintenance, VersionCleanup versionCleanup,
		ActorReceiptScanner receiptScanner, SessionReader sessionReader, Clock clock,
		PlatformTransactionManager transactionManager, AdvisoryLocks advisoryLocks) {
		this.actorKindRepository = actorKindRepository;
		this.openActorRepository = openActorRepository;
		this.sessionPublisher = sessionPublisher;
		this.firstTouchMaintenance = firstTouchMaintenance;
		this.versionCleanup = versionCleanup;
		this.receiptScanner = receiptScanner;
		this.sessionReader = sessionReader;
		this.clock = clock;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.advisoryLocks = advisoryLocks;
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
		List<BuildCandidate> candidates = actorKindRepository.findBuildCandidates(PageRequest.of(0, kindLimit));
		if (candidates.isEmpty()) {
			return List.of();
		}
		UUID[] projectIds = candidates.stream().map(BuildCandidate::getProjectId).toArray(UUID[]::new);
		String[] kinds = candidates.stream().map(BuildCandidate::getKind).toArray(String[]::new);
		transactionTemplate.executeWithoutResult((status) -> actorKindRepository.markAttempted(projectIds, kinds, publishAt));
		Set<String> openKinds = new HashSet<>();
		for (Object[] row : openActorRepository.findOpenKinds(List.of(projectIds))) {
			openKinds.add(row[0] + ":" + row[1]);
		}
		Set<String> forcedActive = new HashSet<>();
		Map<String, ChangeTarget> changeTargets = new HashMap<>();
		Map<String, Instant> idleHorizons = new HashMap<>();
		for (BuildCandidate candidate : candidates) {
			String key = candidateKey(candidate);
			boolean active = candidate.getReceiptUntil() == null || candidate.getBuiltAt() == null
				|| candidate.isPendingEdit() || candidate.isActivityInstallPending()
				|| !candidate.isOpenActorsInitialized() || openKinds.contains(key);
			if (active) {
				forcedActive.add(key);
				continue;
			}
			Instant horizon = receiptScanner.horizonFor(publishAt, candidate.getReceiptUntil());
			if (horizon.isAfter(candidate.getReceiptUntil())) {
				if (!isNoneKind(candidate)) {
					changeTargets.put(key, new ChangeTarget(key, candidate.getProjectId(), candidate.getKind(),
						candidate.getReceiptUntil(), horizon,
						publishAt.minus(Duration.ofDays(candidate.getRetentionDays()))));
				}
				idleHorizons.put(key, horizon);
			} else {
				idleHorizons.put(key, candidate.getReceiptUntil());
			}
		}
		Set<String> changed = receiptScanner.kindsWithReceiptChanges(List.copyOf(changeTargets.values()));
		List<UUID> idleProjects = new ArrayList<>();
		List<String> idleKinds = new ArrayList<>();
		List<Instant> idleExpected = new ArrayList<>();
		List<Instant> idleTargets = new ArrayList<>();
		for (BuildCandidate candidate : candidates) {
			String key = candidateKey(candidate);
			if (forcedActive.contains(key) || changed.contains(key)) {
				continue;
			}
			Instant horizon = idleHorizons.get(key);
			if (horizon.isAfter(candidate.getReceiptUntil())) {
				idleProjects.add(candidate.getProjectId());
				idleKinds.add(candidate.getKind());
				idleExpected.add(candidate.getReceiptUntil());
				idleTargets.add(horizon);
			}
		}
		if (!idleProjects.isEmpty()) {
			UUID[] idleProjectIds = idleProjects.toArray(UUID[]::new);
			String[] idleKindNames = idleKinds.toArray(String[]::new);
			Instant[] expectedWatermarks = idleExpected.toArray(Instant[]::new);
			Instant[] targetWatermarks = idleTargets.toArray(Instant[]::new);
			transactionTemplate.executeWithoutResult((status) -> actorKindRepository.advanceIdleWatermarks(
				idleProjectIds, idleKindNames, expectedWatermarks, targetWatermarks, publishAt));
		}
		List<KindBuild> builds = new ArrayList<>(candidates.size());
		for (BuildCandidate candidate : candidates) {
			String key = candidateKey(candidate);
			if (forcedActive.contains(key) || changed.contains(key)) {
				builds.add(buildKind(candidate, publishAt));
				continue;
			}
			if (isNoneKind(candidate)) {
				cleanUpIdleKind(candidate);
			}
			Duration lag = candidate.getReceiptUntil() == null ? null
				: Duration.between(candidate.getReceiptUntil(), publishAt);
			KindBuild idle = new KindBuild(candidate.getProjectId(), candidate.getKind(),
				SessionPublisher.PublicationResult.Outcome.NOTHING_TO_PUBLISH, candidate.getPublishedRevision(), 0, 0,
				lag, false);
			logBuild(idle);
			builds.add(idle);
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
	private KindBuild buildKind(BuildCandidate kind, Instant publishAt) {
		UUID projectId = kind.getProjectId();
		String kindName = kind.getKind();
		Duration lag = kind.getReceiptUntil() == null ? null : Duration.between(kind.getReceiptUntil(), publishAt);
		try {
			SessionPublisher.PublicationResult result = sessionPublisher.publish(projectId, kindName, publishAt, 0);
			if (result.outcome() == SessionPublisher.PublicationResult.Outcome.INSTALL_REQUIRED) {
				Map<String, Long> installedRevisions = firstTouchMaintenance.install(projectId);
				result = sessionPublisher.publish(projectId, kindName, publishAt,
					installedRevisions.getOrDefault(kindName, 0L));
			}
			if (result.outcome() != SessionPublisher.PublicationResult.Outcome.BUSY) {
				cleanUpVersions(projectId, kindName);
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
	 * Removes the versions of a kind that no reader can use, unless a publication holds the kind's lock.
	 *
	 * @param projectId the project
	 * @param kindName the kind
	 */
	private void cleanUpVersions(UUID projectId, String kindName) {
		transactionTemplate.executeWithoutResult((status) -> {
			if (advisoryLocks.tryLock(ActorKindRepository.publicationLockKey(projectId, kindName))) {
				versionCleanup.cleanup(projectId, kindName, () -> publishedRevision(projectId, kindName), clock.instant());
			}
		});
	}

	/**
	 * Tells whether a candidate kind is in the NONE mode, which has no sessions to build. Its rules are the published ones, so
	 * a staged edit is still handled by the candidate's pending flag.
	 *
	 * @param candidate the candidate kind
	 * @return {@code true} when the published rules have no session mode
	 */
	private static boolean isNoneKind(BuildCandidate candidate) {
		return ActorRules.Mode.NONE.name().equals(candidate.getMode());
	}

	/**
	 * Cleans up an idle NONE kind. Its publications are skipped, so this is the only run that removes the versions a switch
	 * away from sessions left behind. The stored-version probe keeps a kind with no versions to remove at one cheap read. A
	 * failure is logged and does not stop the batch.
	 *
	 * @param candidate the idle kind
	 */
	private void cleanUpIdleKind(BuildCandidate candidate) {
		try {
			if (sessionReader.hasStoredVersions(candidate.getProjectId(), candidate.getKind())) {
				cleanUpVersions(candidate.getProjectId(), candidate.getKind());
			}
		} catch (RuntimeException exception) {
			LOGGER.warn("Cleanup of idle actor kind {} of project {} failed; other kinds continue", candidate.getKind(),
				candidate.getProjectId(), exception);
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

	private static String candidateKey(BuildCandidate candidate) {
		return candidate.getProjectId() + ":" + candidate.getKind();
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

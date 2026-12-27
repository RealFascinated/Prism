package cc.fascinated.prism.tenancy.project.service;

import cc.fascinated.prism.analytics.actor.service.maintenance.ActorMaintenance;
import cc.fascinated.prism.analytics.actor.service.maintenance.FirstTouchMaintenance;
import cc.fascinated.prism.analytics.clickhouse.maintenance.ProjectEventMaintenance;
import cc.fascinated.prism.analytics.usage.service.UsageCounters;
import cc.fascinated.prism.tenancy.project.icon.ProjectIconService;
import cc.fascinated.prism.tenancy.project.repository.ProjectDataRepository;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The background work behind deleting a project, wiping its data and changing its retention. Every operation is
 * idempotent, so the scheduler can retry it after any failure or crash.
 */
@Service
public class ProjectCleanupService {

	private static final Logger LOGGER = LoggerFactory.getLogger(ProjectCleanupService.class);

	private final ProjectRepository projectRepository;
	private final ProjectDataRepository projectDataRepository;
	private final ProjectEventMaintenance eventMaintenance;
	private final ProjectIconService iconService;
	private final ActorMaintenance actorMaintenance;
	private final FirstTouchMaintenance firstTouchMaintenance;
	private final UsageCounters usageCounters;
	private final TransactionTemplate transactionTemplate;
	private final Clock clock;

	/**
	 * Creates the service.
	 *
	 * @param projectRepository reads and removes the project
	 * @param projectDataRepository wipes and resets the project's Postgres data
	 * @param eventMaintenance deletes and rewrites the project's stored rows
	 * @param iconService removes the project's icon object
	 * @param actorMaintenance fences the project's actor data around a mutation and reconciles its derived rows
	 * @param firstTouchMaintenance repairs the project's first touches after a retention change
	 * @param usageCounters drops the project's usage counts that were not flushed yet
	 * @param transactionManager runs the Postgres wipe in one transaction
	 * @param clock the time retention is measured from
	 */
	public ProjectCleanupService(ProjectRepository projectRepository, ProjectDataRepository projectDataRepository,
		ProjectEventMaintenance eventMaintenance, ProjectIconService iconService, ActorMaintenance actorMaintenance,
		FirstTouchMaintenance firstTouchMaintenance, UsageCounters usageCounters,
		PlatformTransactionManager transactionManager, Clock clock) {
		this.projectRepository = projectRepository;
		this.projectDataRepository = projectDataRepository;
		this.eventMaintenance = eventMaintenance;
		this.iconService = iconService;
		this.actorMaintenance = actorMaintenance;
		this.firstTouchMaintenance = firstTouchMaintenance;
		this.usageCounters = usageCounters;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	/**
	 * Removes a project whose deletion was requested. The ClickHouse rows go first and are verified gone, then the icon
	 * object, and only then is the Postgres row removed (cascading to its members, keys and dashboards): the other order
	 * would lose the ids that identify the rows and orphan them. Ingest stops accepting the project's writes at the
	 * request, so the fence drains from then and a deletion scheduled after the drain starts at once. A project that was
	 * not marked for deletion is left alone.
	 *
	 * @param projectId the project
	 * @throws IllegalStateException when rows are still present after the delete, so the task is retried
	 */
	public void deleteProject(UUID projectId) {
		Optional<Instant> requestedAt = projectRepository.findDeletionRequestedAt(projectId);
		if (requestedAt.isEmpty()) {
			LOGGER.warn("Skipping deletion of project {}: not marked for deletion or already removed", projectId);
			return;
		}
		actorMaintenance.fence(projectId, requestedAt.get());
		eventMaintenance.deleteProjectRows(projectId);
		List<String> remaining = eventMaintenance.tablesWithRows(projectId);
		if (!remaining.isEmpty()) {
			throw new IllegalStateException("Project " + projectId + " still has rows in " + remaining);
		}
		iconService.deleteObject(projectId);
		projectRepository.deleteRequestedProject(projectId);
	}

	/**
	 * Removes every stored event, metric, actor and definition of a project, and resets what they were built from, while
	 * keeping the project itself with its members, keys, dashboards, saved segments, icon, actor kind rules and its
	 * Minecraft server and vote site registrations. The fence holds ingest back for the whole wipe, and the ClickHouse rows
	 * are verified gone before the Postgres data is removed, so a retry after a failure repeats only what is left. Ingest
	 * accepts the project again afterwards, and it registers the event names and property keys it receives anew. A project
	 * that no longer exists, or is marked for deletion, is skipped.
	 *
	 * @param projectId the project
	 * @throws IllegalStateException when rows are still present after the delete, so the task is retried
	 */
	public void wipeProjectData(UUID projectId) {
		if (projectRepository.findById(projectId).isEmpty()) {
			LOGGER.warn("Skipping data wipe of project {}: not found or marked for deletion", projectId);
			return;
		}
		actorMaintenance.fence(projectId);
		eventMaintenance.deleteProjectRows(projectId);
		List<String> remaining = eventMaintenance.tablesWithRows(projectId);
		if (!remaining.isEmpty()) {
			throw new IllegalStateException("Project " + projectId + " still has rows in " + remaining);
		}
		usageCounters.forgetProject(projectId);
		transactionTemplate.executeWithoutResult((status) -> {
			projectDataRepository.deleteEventDefinitions(projectId);
			projectDataRepository.deletePropertyDefinitions(projectId);
			projectDataRepository.deleteMetricKinds(projectId);
			projectDataRepository.deleteUsage(projectId);
			projectDataRepository.deleteActorTraits(projectId);
			projectDataRepository.deleteOpenActors(projectId);
			projectDataRepository.resetActorKindBuildState(projectId);
			projectDataRepository.resetRegistryWatermark(projectId);
		});
		actorMaintenance.unfence(projectId);
	}

	/**
	 * When the deletion of a project requested at {@code requestedAt} should run: once the writes ingest accepted before
	 * the request have reached ClickHouse, so the run neither waits on a scheduler thread nor finds rows arriving late.
	 *
	 * @param requestedAt when the deletion was requested
	 * @return the time to schedule the deletion task at
	 */
	public Instant deletionStartsAt(Instant requestedAt) {
		return actorMaintenance.drainedAt(requestedAt);
	}

	/**
	 * Applies the project's current retention to its stored events and actor data. The project is fenced for the whole
	 * change, so ingest and publication wait. Expired rows are removed first, so a retention increase never brings back
	 * rows the old retention dropped. The session versions are then rebuilt by a staged revision, which the build
	 * publishes and which replays only retained input. Reading the value at run time means a burst of changes converges
	 * on the latest one. A project that no longer exists is skipped.
	 *
	 * @param projectId the project
	 */
	public void applyRetention(UUID projectId) {
		projectRepository.findRetentionDays(projectId).ifPresent((retentionDays) -> {
			actorMaintenance.fence(projectId);
			long nowMillis = clock.millis();
			eventMaintenance.removeExpired(projectId, retentionDays, nowMillis);
			firstTouchMaintenance.reconcileRetention(projectId, retentionDays);
			eventMaintenance.updateRetention(projectId, retentionDays);
			actorMaintenance.reconcileActorDay(projectId, retentionDays,
				LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC));
			actorMaintenance.stageRebuild(projectId);
			actorMaintenance.unfence(projectId);
		});
	}
}

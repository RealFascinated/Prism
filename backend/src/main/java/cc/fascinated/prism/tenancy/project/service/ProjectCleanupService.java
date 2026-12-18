package cc.fascinated.prism.tenancy.project.service;

import cc.fascinated.prism.analytics.actor.service.maintenance.ActorMaintenance;
import cc.fascinated.prism.analytics.actor.service.maintenance.FirstTouchMaintenance;
import cc.fascinated.prism.analytics.clickhouse.maintenance.ProjectEventMaintenance;
import cc.fascinated.prism.tenancy.project.icon.ProjectIconService;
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

/**
 * The background work behind deleting a project and changing its retention. Both operations are idempotent, so the
 * scheduler can retry them after any failure or crash.
 */
@Service
public class ProjectCleanupService {

	private static final Logger LOGGER = LoggerFactory.getLogger(ProjectCleanupService.class);

	private final ProjectRepository projectRepository;
	private final ProjectEventMaintenance eventMaintenance;
	private final ProjectIconService iconService;
	private final ActorMaintenance actorMaintenance;
	private final FirstTouchMaintenance firstTouchMaintenance;
	private final Clock clock;

	/**
	 * Creates the service.
	 *
	 * @param projectRepository reads and removes the project
	 * @param eventMaintenance deletes and rewrites the project's stored rows
	 * @param iconService removes the project's icon object
	 * @param actorMaintenance fences the project's actor data around a mutation and reconciles its derived rows
	 * @param firstTouchMaintenance repairs the project's first touches after a retention change
	 * @param clock the time retention is measured from
	 */
	public ProjectCleanupService(ProjectRepository projectRepository, ProjectEventMaintenance eventMaintenance,
		ProjectIconService iconService, ActorMaintenance actorMaintenance, FirstTouchMaintenance firstTouchMaintenance,
		Clock clock) {
		this.projectRepository = projectRepository;
		this.eventMaintenance = eventMaintenance;
		this.iconService = iconService;
		this.actorMaintenance = actorMaintenance;
		this.firstTouchMaintenance = firstTouchMaintenance;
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

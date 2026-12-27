package cc.fascinated.prism.tenancy.project.service;

import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.OrgPermission;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectEntityAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditTargetType;
import cc.fascinated.prism.platform.audit.service.AuditService;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.persistence.ConstraintViolations;
import cc.fascinated.prism.tenancy.org.model.OrgRole;
import cc.fascinated.prism.tenancy.project.dto.lookup.ProjectListing;
import cc.fascinated.prism.tenancy.project.dto.ProjectResponse;
import cc.fascinated.prism.tenancy.project.model.ProjectRetention;
import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import cc.fascinated.prism.tenancy.project.task.ProjectTasks;
import com.github.kagkarlsson.scheduler.SchedulerClient;
import java.time.Clock;
import java.util.List;
import java.time.Instant;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Projects and their lifecycle. Every operation asks {@link AccessService} first, so permissions are never decided
 * here. Changing the retention updates Postgres and schedules a background task that applies it to the stored events;
 * deleting a project marks it and schedules the task that removes its events and then the project.
 */
@Service
public class ProjectService {

	private final ProjectRepository projectRepository;
	private final AccessService accessService;
	private final SchedulerClient schedulerClient;
	private final AuditService auditService;
	private final Clock clock;
	private final PackRegistry packRegistry;
	private final ActorKindService actorKindService;
	private final ProjectCleanupService cleanupService;

	public ProjectService(ProjectRepository projectRepository, AccessService accessService,
		SchedulerClient schedulerClient, AuditService auditService, Clock clock, PackRegistry packRegistry,
		ActorKindService actorKindService, ProjectCleanupService cleanupService) {
		this.projectRepository = projectRepository;
		this.accessService = accessService;
		this.schedulerClient = schedulerClient;
		this.auditService = auditService;
		this.clock = clock;
		this.packRegistry = packRegistry;
		this.actorKindService = actorKindService;
		this.cleanupService = cleanupService;
	}

	/**
	 * Creates a project in an org.
	 *
	 * @param userId the acting user
	 * @param name the display name
	 * @param slug the handle, unique within the org
	 * @param retentionDays days to keep events, or {@code null} for the default
	 * @param type the project type, or {@code null} for generic
	 * @throws ApiException 400 {@code invalid_project_type} when no project type has that name
	 * @throws ApiException 409 {@code slug_taken} when the slug is in use in the org
	 */
	@Transactional
	public ProjectResponse createProject(UUID userId, UUID orgId, String name, String slug, Integer retentionDays,
		String type) {
		accessService.requireOrgPermission(userId, orgId, OrgPermission.MANAGE_PROJECTS);
		ProjectPack pack = packRegistry.require(type == null ? PackRegistry.DEFAULT_TYPE : type);
		ProjectRow project = new ProjectRow(orgId, slug, name.strip(), pack.type(),
			retentionDays == null ? ProjectRetention.DEFAULT_DAYS : retentionDays, clock.instant());
		saveOrThrowSlugTaken(project);
		actorKindService.enableDefaults(project.getId(), pack);
		auditService.record(AuditEvent.of(AuditAction.PROJECT_CREATED).actor(userId).org(orgId)
			.project(project.getId()).target(AuditTargetType.PROJECT, project.getId())
			.detail(AuditDetailKey.NAME, project.getName()).detail(AuditDetailKey.SLUG, project.getSlug()));
		return ProjectResponse.of(project, ProjectRole.ADMIN);
	}

	/**
	 * Lists the projects the user can see: all of them for org owners and admins, otherwise only those the user is a
	 * member of.
	 *
	 * @param userId the acting user
	 * @return the visible projects with the user's role in each
	 */
	@Transactional(readOnly = true)
	public List<ProjectResponse> listProjects(UUID userId, UUID orgId) {
		OrgRole orgRole = accessService.requireOrgPermission(userId, orgId, OrgPermission.VIEW);
		if (OrgPermission.MANAGE_PROJECTS.isGrantedTo(orgRole)) {
			return projectRepository.findAllOfOrg(orgId).stream()
				.map((project) -> ProjectResponse.of(project, AccessService.ORG_MANAGER_PROJECT_ROLE)).toList();
		}
		return projectRepository.findMemberProjectsOfOrg(orgId, userId);
	}

	/**
	 * Lists every project the user holds a role in across all their orgs, with the role and org name.
	 *
	 * @param userId the acting user
	 * @return the projects ordered by org name and project name, each with the effective role
	 */
	@Transactional(readOnly = true)
	public List<AccessibleProject> listAccessibleProjects(UUID userId) {
		return projectRepository.findListingsOfUser(userId, OrgPermission.MANAGE_PROJECTS.grantedTo()).stream()
			.flatMap((listing) -> AccessService.findProjectRole(listing.orgRole(), listing.projectRole(),
				listing.systemOrg(), listing.userRole())
				.map((role) -> new AccessibleProject(listing, role)).stream())
			.toList();
	}

	/**
	 * A project the user can use.
	 *
	 * @param listing the project and its org name
	 * @param role the role the user effectively holds in it
	 */
	public record AccessibleProject(ProjectListing listing, ProjectRole role) {
	}

	@Transactional(readOnly = true)
	public ProjectResponse getProject(UUID userId, UUID projectId) {
		ProjectAccess access = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		return ProjectResponse.of(access.project(), access.role());
	}

	/**
	 * Changes a project's name, slug and/or retention; fields left {@code null} are kept.
	 *
	 * @param userId the acting user
	 * @param name the new name, or {@code null}
	 * @param slug the new slug, or {@code null}
	 * @param retentionDays the new retention in days, or {@code null}
	 * @throws ApiException 409 {@code slug_taken} when the slug is in use in the org, 409 {@code project_archived}
	 */
	@Transactional
	public ProjectResponse updateProject(UUID userId, UUID projectId, String name, String slug, Integer retentionDays) {
		ProjectEntityAccess access = accessService.requireActiveProjectEntityPermission(userId, projectId,
			ProjectPermission.EDIT_SETTINGS);
		ProjectRow project = access.project();
		if (name != null) {
			project.rename(name.strip());
		}
		if (slug != null) {
			project.changeSlug(slug);
		}
		boolean retentionChanged = retentionDays != null && retentionDays != project.getRetentionDays();
		if (retentionChanged) {
			project.changeRetentionDays(retentionDays);
		}
		saveOrThrowSlugTaken(project);
		if (retentionChanged) {
			Instant scheduledAt = clock.instant();
			schedulerClient.scheduleIfNotExists(
				ProjectTasks.UPDATE_RETENTION.instance(UUID.randomUUID().toString()).data(projectId).build(),
				scheduledAt);
		}
		return ProjectResponse.of(project, access.role());
	}

	/**
	 * Archives a project, which stops ingest and makes it read-only. Archiving an archived project changes nothing.
	 *
	 * @param userId the acting user
	 */
	@Transactional
	public ProjectResponse archiveProject(UUID userId, UUID projectId) {
		ProjectEntityAccess access = accessService.requireProjectEntityPermission(userId, projectId,
			ProjectPermission.ARCHIVE);
		if (!access.project().isArchived()) {
			access.project().archive(clock.instant());
			recordProject(AuditAction.PROJECT_ARCHIVED, userId, access.project());
		}
		return ProjectResponse.of(access.project(), access.role());
	}

	/**
	 * Restores an archived project. Unarchiving an active project changes nothing.
	 *
	 * @param userId the acting user
	 */
	@Transactional
	public ProjectResponse unarchiveProject(UUID userId, UUID projectId) {
		ProjectEntityAccess access = accessService.requireProjectEntityPermission(userId, projectId,
			ProjectPermission.ARCHIVE);
		boolean wasArchived = access.project().isArchived();
		access.project().unarchive();
		if (wasArchived) {
			recordProject(AuditAction.PROJECT_UNARCHIVED, userId, access.project());
		}
		return ProjectResponse.of(access.project(), access.role());
	}

	/**
	 * Requests the deletion of an archived project. The project stops being visible at once; its events and then the
	 * project itself are removed by a background task.
	 *
	 * @param userId the acting user
	 * @throws ApiException 404 {@code project_not_found}, 403 {@code forbidden}, 409 {@code project_not_archived}
	 */
	@Transactional
	public void deleteProject(UUID userId, UUID projectId) {
		ProjectEntityAccess access = accessService.requireProjectEntityPermission(userId, projectId,
			ProjectPermission.DELETE);
		if (!access.project().isArchived()) {
			throw new ApiException(HttpStatus.CONFLICT, "project_not_archived",
				"Archive the project before deleting it");
		}
		Instant now = clock.instant();
		access.project().requestDeletion(now);
		projectRepository.saveAndFlush(access.project());
		recordProject(AuditAction.PROJECT_DELETED, userId, access.project());
		schedulerClient.scheduleIfNotExists(
			ProjectTasks.DELETE_PROJECT.instance(projectId.toString()).data(projectId).build(),
			cleanupService.deletionStartsAt(now));
	}

	/**
	 * Requests the removal of every stored event, metric, actor and definition of a project. The project keeps its members,
	 * keys, dashboards, saved segments, icon and actor kind rules. The removal runs in the background; a request made while
	 * one is already scheduled changes nothing.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @throws ApiException 404 {@code project_not_found}, 403 {@code forbidden}
	 */
	@Transactional
	public void deleteProjectData(UUID userId, UUID projectId) {
		ProjectEntityAccess access = accessService.requireProjectEntityPermission(userId, projectId,
			ProjectPermission.DELETE);
		schedulerClient.scheduleIfNotExists(
			ProjectTasks.WIPE_PROJECT_DATA.instance(projectId.toString()).data(projectId).build(), clock.instant());
		recordProject(AuditAction.PROJECT_DATA_DELETED, userId, access.project());
	}

	private void recordProject(AuditAction action, UUID userId, ProjectRow project) {
		auditService.record(AuditEvent.of(action).actor(userId).org(project.getOrgId()).project(project.getId())
			.target(AuditTargetType.PROJECT, project.getId()).detail(AuditDetailKey.NAME, project.getName()));
	}

	private void saveOrThrowSlugTaken(ProjectRow project) {
		try {
			projectRepository.saveAndFlush(project);
		} catch (DataIntegrityViolationException exception) {
			throw ConstraintViolations.conflictOrSelf(exception, "projects_org_id_slug_key", "slug_taken",
				"This slug is already in use");
		}
	}
}

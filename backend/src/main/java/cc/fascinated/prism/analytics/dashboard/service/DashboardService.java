package cc.fascinated.prism.analytics.dashboard.service;

import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditTargetType;
import cc.fascinated.prism.platform.audit.service.AuditService;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.persistence.ConstraintViolations;
import cc.fascinated.prism.analytics.dashboard.builtin.BuiltinDashboards;
import cc.fascinated.prism.analytics.dashboard.dto.DashboardResponse;
import cc.fascinated.prism.analytics.dashboard.dto.DashboardSummaryResponse;
import cc.fascinated.prism.analytics.dashboard.model.DashboardRow;
import cc.fascinated.prism.analytics.dashboard.repository.DashboardRepository;
import cc.fascinated.prism.analytics.dashboard.repository.DashboardStarRepository;
import cc.fascinated.prism.analytics.dashboard.validation.DashboardDefinitionValidator;
import cc.fascinated.prism.analytics.dashboard.validation.ValidatedDefinition;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A project's dashboards. Every operation asks {@link AccessService} first and uses the project id it returns:
 * viewers read, editors change, and an archived project refuses changes. Stars are per user and count as reading,
 * so they also work on archived projects. Saving a change also snapshots a revision, see
 * {@link DashboardRevisionService}.
 */
@Service
public class DashboardService {

	private final AccessService accessService;
	private final DashboardRepository dashboardRepository;
	private final DashboardStarRepository starRepository;
	private final DashboardDefinitionValidator validator;
	private final JsonMapper jsonMapper;
	private final AuditService auditService;
	private final BuiltinDashboards builtinDashboards;
	private final DashboardRevisionService revisionService;
	private final Clock clock;

	public DashboardService(AccessService accessService, DashboardRepository dashboardRepository,
		DashboardStarRepository starRepository, DashboardDefinitionValidator validator, JsonMapper jsonMapper,
		AuditService auditService, BuiltinDashboards builtinDashboards, DashboardRevisionService revisionService,
		Clock clock) {
		this.accessService = accessService;
		this.dashboardRepository = dashboardRepository;
		this.starRepository = starRepository;
		this.validator = validator;
		this.jsonMapper = jsonMapper;
		this.auditService = auditService;
		this.builtinDashboards = builtinDashboards;
		this.revisionService = revisionService;
		this.clock = clock;
	}

	/**
	 * Creates a dashboard.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param name the name, unique within the project
	 * @param definition the definition document
	 * @param origin where the save came from, or {@code null} for the app
	 * @return the new dashboard
	 * @throws ApiException 400 {@code invalid_dashboard}, 409 {@code name_taken} or {@code project_archived}
	 */
	@Transactional
	public DashboardResponse create(UUID userId, UUID projectId, String name, JsonNode definition,
		WriteOrigin origin) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_DEFINITIONS);
		UUID authorisedProjectId = access.project().getId();
		ValidatedDefinition validated = validator.validate(authorisedProjectId, definition);
		DashboardRow dashboard = new DashboardRow(authorisedProjectId, name.strip(),
			validated.json(), validated.schemaVersion(), userId, clock.instant());
		try {
			dashboardRepository.saveAndFlush(dashboard);
		} catch (DataIntegrityViolationException exception) {
			throw nameTakenOrRethrow(exception);
		}
		revisionService.record(dashboard.getId(), dashboard.getName(), validated.json(), validated.schemaVersion(),
			userId, null, origin);
		recordDashboard(AuditAction.DASHBOARD_CREATED, userId, access.project().getOrgId(), authorisedProjectId,
			dashboard.getId(), dashboard.getName(), origin);
		return toResponse(dashboard, false);
	}

	/**
	 * Lists a project's dashboards by name, without their definitions.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @return the dashboards, each with whether the user starred it
	 */
	@Transactional(readOnly = true)
	public List<DashboardSummaryResponse> list(UUID userId, UUID projectId) {
		UUID authorisedProjectId = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW)
			.project().getId();
		return dashboardRepository.findSummariesOfProject(authorisedProjectId, userId);
	}

	/**
	 * Reads a dashboard with its definition.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param dashboardId the dashboard
	 * @return the dashboard
	 * @throws ApiException 404 {@code dashboard_not_found}
	 */
	@Transactional(readOnly = true)
	public DashboardResponse get(UUID userId, UUID projectId, UUID dashboardId) {
		UUID authorisedProjectId = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW)
			.project().getId();
		DashboardRow dashboard = require(dashboardId, authorisedProjectId);
		return toResponse(dashboard, dashboardRepository.isStarredBy(dashboardId, userId));
	}

	/**
	 * Reads the overview dashboard of a project. It is defined in code and is the same for every project; the access
	 * check is what scopes the queries its panels run.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @return the dashboard definition
	 * @throws ApiException 404 {@code project_not_found}
	 */
	public JsonNode overview(UUID userId, UUID projectId) {
		accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		return builtinDashboards.projectOverview();
	}

	/**
	 * Replaces a dashboard's name and definition if it still has the version the caller read.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param dashboardId the dashboard
	 * @param name the new name
	 * @param definition the new definition document
	 * @param version the version the caller read
	 * @param origin where the save came from, or {@code null} for the app
	 * @return the updated dashboard
	 * @throws ApiException 400 {@code invalid_dashboard}, 404 {@code dashboard_not_found}, 409 {@code version_conflict},
	 * {@code name_taken} or {@code project_archived}
	 */
	@Transactional
	public DashboardResponse update(UUID userId, UUID projectId, UUID dashboardId, String name,
		JsonNode definition, int version, WriteOrigin origin) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_DEFINITIONS);
		UUID authorisedProjectId = access.project().getId();
		DashboardRow current = require(dashboardId, authorisedProjectId);
		ValidatedDefinition validated = validator.validate(authorisedProjectId, definition);
		String strippedName = name.strip();
		boolean changed = !current.getName().equals(strippedName)
			|| !jsonMapper.readTree(current.getDefinition()).equals(jsonMapper.readTree(validated.json()));
		int updated;
		try {
			updated = dashboardRepository.updateIfVersion(dashboardId, authorisedProjectId, version, strippedName,
				validated.json(), validated.schemaVersion(), clock.instant());
		} catch (DataIntegrityViolationException exception) {
			throw nameTakenOrRethrow(exception);
		}
		if (updated == 0) {
			throw new ApiException(HttpStatus.CONFLICT, "version_conflict",
				"The dashboard was changed by someone else. Reload it and apply your changes again");
		}
		if (changed) {
			revisionService.record(dashboardId, strippedName, validated.json(), validated.schemaVersion(), userId, null,
				origin);
			recordDashboard(AuditAction.DASHBOARD_UPDATED, userId, access.project().getOrgId(), authorisedProjectId,
				dashboardId, strippedName, origin);
		}
		return toResponse(require(dashboardId, authorisedProjectId), dashboardRepository.isStarredBy(dashboardId, userId));
	}

	/**
	 * Deletes a dashboard.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param dashboardId the dashboard
	 * @throws ApiException 404 {@code dashboard_not_found}, 409 {@code project_archived}
	 */
	@Transactional
	public void delete(UUID userId, UUID projectId, UUID dashboardId) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_DEFINITIONS);
		UUID authorisedProjectId = access.project().getId();
		String name = require(dashboardId, authorisedProjectId).getName();
		if (dashboardRepository.deleteOfProject(dashboardId, authorisedProjectId) == 0) {
			throw notFound();
		}
		recordDashboard(AuditAction.DASHBOARD_DELETED, userId, access.project().getOrgId(), authorisedProjectId,
			dashboardId, name, null);
	}

	/**
	 * Stars or unstars a dashboard for the user. Repeating either changes nothing.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param dashboardId the dashboard
	 * @param starred {@code true} to star, {@code false} to remove the star
	 * @throws ApiException 404 {@code dashboard_not_found}
	 */
	@Transactional
	public void setStarred(UUID userId, UUID projectId, UUID dashboardId, boolean starred) {
		UUID authorisedProjectId = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW)
			.project().getId();
		require(dashboardId, authorisedProjectId);
		if (starred) {
			starRepository.star(dashboardId, userId, clock.instant());
		} else {
			starRepository.unstar(dashboardId, userId);
		}
	}

	private void recordDashboard(AuditAction action, UUID userId, UUID orgId, UUID projectId, UUID dashboardId,
		String name, WriteOrigin origin) {
		AuditEvent event = AuditEvent.of(action).actor(userId).org(orgId).project(projectId)
			.target(AuditTargetType.DASHBOARD, dashboardId).detail(AuditDetailKey.NAME, name);
		auditService.record(origin == null ? event : DashboardAudit.withOrigin(event, origin));
	}

	private DashboardRow require(UUID dashboardId, UUID projectId) {
		return dashboardRepository.findOfProject(dashboardId, projectId).orElseThrow(DashboardService::notFound);
	}

	private DashboardResponse toResponse(DashboardRow dashboard, boolean starred) {
		return new DashboardResponse(dashboard.getId(), dashboard.getName(),
			jsonMapper.readTree(dashboard.getDefinition()), dashboard.getVersion(), starred, dashboard.getCreatedAt(),
			dashboard.getUpdatedAt());
	}

	private static ApiException notFound() {
		return new ApiException(HttpStatus.NOT_FOUND, "dashboard_not_found", "Dashboard not found");
	}

	static RuntimeException nameTakenOrRethrow(DataIntegrityViolationException exception) {
		return ConstraintViolations.conflictOrSelf(exception, "dashboards_project_id_name_key", "name_taken",
			"A dashboard with this name already exists");
	}
}

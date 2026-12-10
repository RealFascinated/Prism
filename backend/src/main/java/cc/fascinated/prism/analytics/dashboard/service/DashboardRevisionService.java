package cc.fascinated.prism.analytics.dashboard.service;

import cc.fascinated.prism.analytics.dashboard.config.DashboardProperties;
import cc.fascinated.prism.analytics.dashboard.dto.DashboardResponse;
import cc.fascinated.prism.analytics.dashboard.dto.DashboardRevisionPage;
import cc.fascinated.prism.analytics.dashboard.dto.DashboardRevisionResponse;
import cc.fascinated.prism.analytics.dashboard.dto.DashboardRevisionSummaryResponse;
import cc.fascinated.prism.analytics.dashboard.model.DashboardRevisionRow;
import cc.fascinated.prism.analytics.dashboard.model.DashboardRow;
import cc.fascinated.prism.analytics.dashboard.repository.DashboardRepository;
import cc.fascinated.prism.analytics.dashboard.repository.DashboardRevisionRepository;
import cc.fascinated.prism.analytics.dashboard.validation.DashboardDefinitionValidator;
import cc.fascinated.prism.analytics.dashboard.validation.ValidatedDefinition;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditTargetType;
import cc.fascinated.prism.platform.audit.service.AuditService;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The saved history of a dashboard. Every create and every changing update snapshots the dashboard into the next
 * revision in the same transaction; restoring an old revision saves its content as a new revision, so history is never
 * rewritten. Only the newest {@code prism.dashboard.max-revisions} are kept. Reading follows the dashboard's access
 * rules: viewers read, editors restore.
 */
@Service
public class DashboardRevisionService {

	private final AccessService accessService;
	private final DashboardRepository dashboardRepository;
	private final DashboardRevisionRepository revisionRepository;
	private final DashboardDefinitionValidator validator;
	private final DashboardProperties properties;
	private final AuditService auditService;
	private final JsonMapper jsonMapper;
	private final Clock clock;

	public DashboardRevisionService(AccessService accessService, DashboardRepository dashboardRepository,
		DashboardRevisionRepository revisionRepository, DashboardDefinitionValidator validator,
		DashboardProperties properties, AuditService auditService, JsonMapper jsonMapper, Clock clock) {
		this.accessService = accessService;
		this.dashboardRepository = dashboardRepository;
		this.revisionRepository = revisionRepository;
		this.validator = validator;
		this.properties = properties;
		this.auditService = auditService;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
	}

	/**
	 * Snapshots a dashboard's current content as its next revision and deletes revisions past the retention. The
	 * caller must have just written the dashboard row in the same transaction: that write holds the row lock that
	 * keeps concurrent saves from taking the same number.
	 *
	 * @param dashboardId the dashboard
	 * @param name the saved name
	 * @param definition the saved definition as JSON text
	 * @param definitionVersion the schema version of the definition
	 * @param userId the user who saved it
	 * @param restoredFrom the revision number it was restored from, or {@code null}
	 * @param origin where the save came from, or {@code null} for the app
	 */
	@Transactional
	public void record(UUID dashboardId, String name, String definition, int definitionVersion, UUID userId,
		Integer restoredFrom, WriteOrigin origin) {
		int number = revisionRepository.nextNumber(dashboardId);
		revisionRepository.save(new DashboardRevisionRow(dashboardId, number, name, definition, definitionVersion,
			userId, clock.instant(), restoredFrom, origin == null ? null : origin.name()));
		revisionRepository.deleteUpTo(dashboardId, number - properties.maxRevisions());
	}

	/**
	 * Lists a dashboard's revisions, newest first, without their definitions.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param dashboardId the dashboard
	 * @param cursor the {@code nextCursor} of the previous page, or {@code null} for the first page
	 * @param limit revisions per page, or {@code null} for the default
	 * @return one page and the cursor of the next one
	 * @throws ApiException 400 {@code invalid_revision_query}, 404 {@code dashboard_not_found}
	 */
	@Transactional(readOnly = true)
	public DashboardRevisionPage list(UUID userId, UUID projectId, UUID dashboardId, String cursor, Integer limit) {
		UUID authorisedProjectId = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW)
			.project().getId();
		requireDashboard(dashboardId, authorisedProjectId);
		int pageSize = limit == null ? properties.revisionsDefaultLimit() : limit;
		if (pageSize < 1 || pageSize > properties.revisionsMaxLimit()) {
			throw invalidQuery("The limit must be between 1 and " + properties.revisionsMaxLimit());
		}
		List<DashboardRevisionSummaryResponse> revisions = new ArrayList<>(revisionRepository.findSummaries(
			dashboardId, decodeCursor(cursor), PageRequest.of(0, pageSize + 1)));
		if (revisions.size() <= pageSize) {
			return new DashboardRevisionPage(revisions, null);
		}
		revisions.removeLast();
		return new DashboardRevisionPage(revisions, String.valueOf(revisions.getLast().number()));
	}

	/**
	 * Reads one revision with its definition.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param dashboardId the dashboard
	 * @param revisionNumber the revision
	 * @return the revision
	 * @throws ApiException 404 {@code dashboard_not_found} or {@code revision_not_found}
	 */
	@Transactional(readOnly = true)
	public DashboardRevisionResponse get(UUID userId, UUID projectId, UUID dashboardId, int revisionNumber) {
		UUID authorisedProjectId = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW)
			.project().getId();
		requireDashboard(dashboardId, authorisedProjectId);
		DashboardRevisionRow revision = requireRevision(dashboardId, revisionNumber);
		DashboardRevisionSummaryResponse summary = revisionRepository.findSummary(dashboardId, revisionNumber)
			.orElseThrow(DashboardRevisionService::revisionNotFound);
		return new DashboardRevisionResponse(summary.number(), summary.name(),
			jsonMapper.readTree(revision.getDefinition()), summary.createdAt(), summary.authorId(),
			summary.authorName(), summary.authorEmail(), summary.restoredFrom(), summary.source());
	}

	/**
	 * Makes a dashboard's content equal to an old revision by saving that content as a new revision. The revision
	 * is validated again, so one that no longer passes (for example a query the current rules reject) is refused.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param dashboardId the dashboard
	 * @param revisionNumber the revision to restore
	 * @param origin where the restore came from, or {@code null} for the app
	 * @return the updated dashboard
	 * @throws ApiException 404 {@code dashboard_not_found} or {@code revision_not_found}, 409 {@code name_taken},
	 * {@code version_conflict} or {@code project_archived}, 422 {@code revision_not_restorable}
	 */
	@Transactional
	public DashboardResponse restore(UUID userId, UUID projectId, UUID dashboardId, int revisionNumber,
		WriteOrigin origin) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_DEFINITIONS);
		UUID authorisedProjectId = access.project().getId();
		DashboardRow dashboard = requireDashboard(dashboardId, authorisedProjectId);
		DashboardRevisionRow revision = requireRevision(dashboardId, revisionNumber);
		ValidatedDefinition validated;
		try {
			validated = validator.validate(authorisedProjectId, jsonMapper.readTree(revision.getDefinition()));
		} catch (ApiException invalid) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "revision_not_restorable",
				"This revision can no longer be restored: " + invalid.getMessage());
		}
		int updated;
		try {
			updated = dashboardRepository.updateIfVersion(dashboardId, authorisedProjectId, dashboard.getVersion(),
				revision.getName(), validated.json(), validated.schemaVersion(), clock.instant());
		} catch (DataIntegrityViolationException exception) {
			throw DashboardService.nameTakenOrRethrow(exception);
		}
		if (updated == 0) {
			throw new ApiException(HttpStatus.CONFLICT, "version_conflict",
				"The dashboard was changed by someone else. Reload it and try again");
		}
		record(dashboardId, revision.getName(), validated.json(), validated.schemaVersion(), userId, revisionNumber,
			origin);
		AuditEvent event = AuditEvent.of(AuditAction.DASHBOARD_RESTORED).actor(userId)
			.org(access.project().getOrgId()).project(authorisedProjectId)
			.target(AuditTargetType.DASHBOARD, dashboardId).detail(AuditDetailKey.NAME, revision.getName())
			.detail(AuditDetailKey.REVISION, revisionNumber);
		auditService.record(origin == null ? event : DashboardAudit.withOrigin(event, origin));
		DashboardRow restored = requireDashboard(dashboardId, authorisedProjectId);
		return new DashboardResponse(restored.getId(), restored.getName(),
			jsonMapper.readTree(restored.getDefinition()), restored.getVersion(),
			dashboardRepository.isStarredBy(dashboardId, userId), restored.getCreatedAt(), restored.getUpdatedAt());
	}

	/**
	 * The number of a dashboard's newest revision. The caller must already have been authorised for the dashboard.
	 *
	 * @param dashboardId the dashboard
	 * @return the newest revision number, 0 when there is none
	 */
	@Transactional(readOnly = true)
	public int latestNumber(UUID dashboardId) {
		return revisionRepository.nextNumber(dashboardId) - 1;
	}

	private DashboardRow requireDashboard(UUID dashboardId, UUID projectId) {
		return dashboardRepository.findOfProject(dashboardId, projectId).orElseThrow(() -> new ApiException(
			HttpStatus.NOT_FOUND, "dashboard_not_found", "Dashboard not found"));
	}

	private DashboardRevisionRow requireRevision(UUID dashboardId, int revisionNumber) {
		return revisionRepository.findOfDashboard(dashboardId, revisionNumber)
			.orElseThrow(DashboardRevisionService::revisionNotFound);
	}

	private static int decodeCursor(String cursor) {
		if (cursor == null || cursor.isEmpty()) {
			return Integer.MAX_VALUE;
		}
		try {
			return Integer.parseInt(cursor);
		} catch (NumberFormatException invalidCursor) {
			throw invalidQuery("The cursor is not valid");
		}
	}

	private static ApiException invalidQuery(String detail) {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_revision_query", detail);
	}

	private static ApiException revisionNotFound() {
		return new ApiException(HttpStatus.NOT_FOUND, "revision_not_found", "Revision not found");
	}
}

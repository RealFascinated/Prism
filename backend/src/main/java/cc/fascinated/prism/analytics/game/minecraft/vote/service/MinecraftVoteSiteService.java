package cc.fascinated.prism.analytics.game.minecraft.vote.service;

import cc.fascinated.prism.analytics.game.minecraft.MinecraftProjects;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerDeletionState;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerRow;
import cc.fascinated.prism.analytics.game.minecraft.server.repository.MinecraftServerRepository;
import cc.fascinated.prism.analytics.game.minecraft.vote.dto.MinecraftVoteSiteRequest;
import cc.fascinated.prism.analytics.game.minecraft.vote.dto.MinecraftVoteSiteResponse;
import cc.fascinated.prism.analytics.game.minecraft.vote.dto.MinecraftVoteSiteUpdateRequest;
import cc.fascinated.prism.analytics.game.minecraft.vote.model.MinecraftVoteSiteRow;
import cc.fascinated.prism.analytics.game.minecraft.vote.repository.MinecraftVoteSiteRepository;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.persistence.ConstraintViolations;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditTargetType;
import cc.fascinated.prism.platform.audit.service.AuditService;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages a Minecraft project's vote sites. A vote is accepted only from an enabled site, and only when the server that
 * reports it is the site's reporter. Changing a site affects votes received after the change.
 */
@Service
public class MinecraftVoteSiteService {

	/** The most vote sites a project may configure. */
	public static final int MAX_VOTE_SITES_PER_PROJECT = 25;

	/** A site name as votes carry it: letters, digits, spaces, dots, underscores and hyphens, starting with a letter or digit. */
	private static final Pattern SITE_PATTERN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9 ._-]{0,63}");

	private static final String SITE_CONSTRAINT = "minecraft_vote_sites_project_id_site_key";

	private final MinecraftVoteSiteRepository siteRepository;
	private final MinecraftServerRepository serverRepository;
	private final ProjectRepository projectRepository;
	private final AccessService accessService;
	private final AuditService auditService;
	private final Clock clock;

	public MinecraftVoteSiteService(MinecraftVoteSiteRepository siteRepository,
		MinecraftServerRepository serverRepository, ProjectRepository projectRepository, AccessService accessService,
		AuditService auditService, Clock clock) {
		this.siteRepository = siteRepository;
		this.serverRepository = serverRepository;
		this.projectRepository = projectRepository;
		this.accessService = accessService;
		this.auditService = auditService;
		this.clock = clock;
	}

	/**
	 * Lists a project's vote sites by name. Readable while the project is archived.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @return the sites
	 * @throws ApiException 404 {@code project_not_found}, 404 {@code minecraft_not_enabled}
	 */
	@Transactional(readOnly = true)
	public List<MinecraftVoteSiteResponse> list(UUID userId, UUID projectId) {
		ProjectAccess access = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		MinecraftProjects.require(access.project());
		return siteRepository.listOfProject(projectId, PageRequest.of(0, MAX_VOTE_SITES_PER_PROJECT)).stream()
			.map(MinecraftVoteSiteResponse::of).toList();
	}

	/**
	 * Reads one vote site.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param siteId the site's ID
	 * @return the site
	 * @throws ApiException 404 {@code vote_site_not_found}, 404 {@code minecraft_not_enabled}
	 */
	@Transactional(readOnly = true)
	public MinecraftVoteSiteResponse get(UUID userId, UUID projectId, UUID siteId) {
		ProjectAccess access = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		MinecraftProjects.require(access.project());
		return MinecraftVoteSiteResponse.of(findSite(projectId, siteId));
	}

	/**
	 * Adds a vote site, or adds back a removed site with the same name. The project row is locked so concurrent adds
	 * cannot pass the limit together.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param request the site name, label, reporter and enabled flag
	 * @return the new site
	 * @throws ApiException 400 {@code invalid_vote_site} for a name votes cannot carry, 400 {@code invalid_reporter} for a
	 *                      server that is not an active server of the project, 409 {@code vote_site_exists}, 409
	 *                      {@code vote_site_limit_reached}, 409 {@code project_archived}, 403 {@code forbidden}
	 */
	@Transactional
	public MinecraftVoteSiteResponse create(UUID userId, UUID projectId, MinecraftVoteSiteRequest request) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_SETTINGS);
		MinecraftProjects.require(access.project());
		String site = normalizeSite(request.site());
		requireActiveReporter(projectId, request.reporterId());
		projectRepository.findByIdForUpdate(projectId);
		if (siteRepository.countOfProject(projectId) >= MAX_VOTE_SITES_PER_PROJECT) {
			throw new ApiException(HttpStatus.CONFLICT, "vote_site_limit_reached",
				"A project can configure at most " + MAX_VOTE_SITES_PER_PROJECT + " vote sites. Remove one before adding another");
		}
		MinecraftVoteSiteRow existing = siteRepository.findAnyByProjectAndSite(projectId, site).orElse(null);
		if (existing != null) {
			if (existing.getRemovedAt() == null) {
				throw voteSiteExists();
			}
			if (siteRepository.reviveOfProject(projectId, existing.getId(), request.name().strip(),
				request.reporterId(), request.enabled(), clock.instant()) == 0) {
				throw voteSiteExists();
			}
			auditService.record(AuditEvent.of(AuditAction.MINECRAFT_VOTE_SITE_CREATED).actor(userId)
				.org(access.project().getOrgId()).project(projectId)
				.target(AuditTargetType.MINECRAFT_VOTE_SITE, existing.getId()).detail(AuditDetailKey.SITE, site));
			return MinecraftVoteSiteResponse.of(findSite(projectId, existing.getId()));
		}
		MinecraftVoteSiteRow row = new MinecraftVoteSiteRow(projectId, site, request.name().strip(),
			request.reporterId(), request.enabled(), clock.instant());
		try {
			siteRepository.saveAndFlush(row);
		} catch (DataIntegrityViolationException exception) {
			throw ConstraintViolations.conflictOrSelf(exception, SITE_CONSTRAINT, "vote_site_exists",
				"This vote site is already configured");
		}
		auditService.record(AuditEvent.of(AuditAction.MINECRAFT_VOTE_SITE_CREATED).actor(userId)
			.org(access.project().getOrgId()).project(projectId)
			.target(AuditTargetType.MINECRAFT_VOTE_SITE, row.getId()).detail(AuditDetailKey.SITE, site));
		return MinecraftVoteSiteResponse.of(row);
	}

	/**
	 * Changes a vote site's label, reporter and enabled flag. The name votes arrive with cannot change.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param siteId the site's ID
	 * @param request the revision read, label, reporter and enabled flag
	 * @return the site after the change
	 * @throws ApiException 400 {@code invalid_reporter}, 404 {@code vote_site_not_found}, 409 {@code version_conflict} when
	 *                      the site changed since it was read, 409 {@code project_archived}, 403 {@code forbidden}
	 */
	@Transactional
	public MinecraftVoteSiteResponse update(UUID userId, UUID projectId, UUID siteId,
		MinecraftVoteSiteUpdateRequest request) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_SETTINGS);
		MinecraftProjects.require(access.project());
		MinecraftVoteSiteRow current = findSite(projectId, siteId);
		requireActiveReporter(projectId, request.reporterId());
		if (siteRepository.updateOfProject(projectId, siteId, request.expectedRevision(), request.name().strip(),
			request.reporterId(), request.enabled(), clock.instant()) == 0) {
			throw versionConflict();
		}
		auditService.record(AuditEvent.of(AuditAction.MINECRAFT_VOTE_SITE_UPDATED).actor(userId)
			.org(access.project().getOrgId()).project(projectId)
			.target(AuditTargetType.MINECRAFT_VOTE_SITE, siteId).detail(AuditDetailKey.SITE, current.getSite()));
		return MinecraftVoteSiteResponse.of(findSite(projectId, siteId));
	}

	/**
	 * Removes a vote site. Its votes stop being accepted at once and votes from it do not add it back; votes already
	 * stored are kept.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param siteId the site's ID
	 * @param expectedRevision the revision the caller read
	 * @throws ApiException 404 {@code vote_site_not_found}, 409 {@code version_conflict}, 409 {@code project_archived},
	 *                      403 {@code forbidden}
	 */
	@Transactional
	public void delete(UUID userId, UUID projectId, UUID siteId, long expectedRevision) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_SETTINGS);
		MinecraftProjects.require(access.project());
		MinecraftVoteSiteRow current = findSite(projectId, siteId);
		if (siteRepository.deleteOfProject(projectId, siteId, expectedRevision, clock.instant()) == 0) {
			throw versionConflict();
		}
		auditService.record(AuditEvent.of(AuditAction.MINECRAFT_VOTE_SITE_DELETED).actor(userId)
			.org(access.project().getOrgId()).project(projectId)
			.target(AuditTargetType.MINECRAFT_VOTE_SITE, siteId).detail(AuditDetailKey.SITE, current.getSite()));
	}

	/**
	 * Removes every vote site a deleted server reported. Runs inside the server deletion, so no site is left pointing at a
	 * server that no longer exists.
	 *
	 * @param projectId the project the server belongs to
	 * @param serverId the deleted server
	 */
	@Transactional
	public void deleteOfReporter(UUID projectId, UUID serverId) {
		siteRepository.deleteOfReporter(projectId, serverId);
	}

	private MinecraftVoteSiteRow findSite(UUID projectId, UUID siteId) {
		return siteRepository.findOfProject(projectId, siteId).orElseThrow(() -> new ApiException(
			HttpStatus.NOT_FOUND, "vote_site_not_found", "Vote site not found"));
	}

	/**
	 * Refuses a reporter that is not an active server of the project. Archived and deleted servers cannot send votes, so a
	 * site must not be handed to one.
	 *
	 * @param projectId the project
	 * @param reporterId the server the caller chose
	 * @throws ApiException 400 {@code invalid_reporter}
	 */
	private void requireActiveReporter(UUID projectId, UUID reporterId) {
		boolean active = serverRepository.findIngestStates(projectId, Set.of(reporterId)).stream()
			.anyMatch((server) -> isActive(server));
		if (!active) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_reporter",
				"Choose a server of this project that is not archived or deleted");
		}
	}

	private static boolean isActive(MinecraftServerRow server) {
		return server.getDeletionState() == MinecraftServerDeletionState.ACTIVE && server.getArchivedAt() == null;
	}

	/**
	 * Trims a site name and refuses one that votes could not carry.
	 *
	 * @param value the name the caller sent
	 * @return the trimmed name, compared exactly as votes carry it
	 * @throws ApiException 400 {@code invalid_vote_site}
	 */
	static boolean isValidSiteName(String site) {
		return SITE_PATTERN.matcher(site).matches();
	}

	private static String normalizeSite(String value) {
		String site = value.strip();
		if (!isValidSiteName(site)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_vote_site",
				"Use letters, digits, spaces, dots, underscores or hyphens, starting with a letter or digit");
		}
		return site;
	}

	private static ApiException voteSiteExists() {
		return new ApiException(HttpStatus.CONFLICT, "vote_site_exists", "This vote site is already configured");
	}

	private static ApiException versionConflict() {
		return new ApiException(HttpStatus.CONFLICT, "version_conflict",
			"The vote site changed since it was read. Reload it and try again");
	}
}

package cc.fascinated.prism.analytics.game.minecraft.domain.service;

import cc.fascinated.prism.analytics.game.minecraft.MinecraftProjects;
import cc.fascinated.prism.analytics.game.minecraft.domain.dto.MinecraftDomainRequest;
import cc.fascinated.prism.analytics.game.minecraft.domain.dto.MinecraftDomainResponse;
import cc.fascinated.prism.analytics.game.minecraft.domain.dto.MinecraftDomainUpdateRequest;
import cc.fascinated.prism.analytics.game.minecraft.domain.model.MinecraftDomainRow;
import cc.fascinated.prism.analytics.game.minecraft.domain.repository.MinecraftDomainRepository;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.persistence.ConstraintViolations;
import cc.fascinated.prism.common.validation.DomainNames;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages a Minecraft project's join domain list. Only a listed host is recorded on a join event; ingest drops any other
 * host from the event and keeps the join. Changing the list affects new events only, so history keeps the hosts it was
 * recorded with.
 */
@Service
public class MinecraftDomainService {

	/** The most domains a project may list. Also the size of a full list, so one read returns every domain. */
	public static final int MAX_DOMAINS_PER_PROJECT = 100;

	/** Labels the pages use for missing values; they cannot be used as host keys. */
	private static final Set<String> RESERVED_HOSTS = Set.of("unattributed", "unknown");

	private static final String DOMAIN_CONSTRAINT = "minecraft_domains_project_id_host_key";

	private final MinecraftDomainRepository domainRepository;
	private final ProjectRepository projectRepository;
	private final AccessService accessService;
	private final AuditService auditService;
	private final Clock clock;

	public MinecraftDomainService(MinecraftDomainRepository domainRepository, ProjectRepository projectRepository,
		AccessService accessService, AuditService auditService, Clock clock) {
		this.domainRepository = domainRepository;
		this.projectRepository = projectRepository;
		this.accessService = accessService;
		this.auditService = auditService;
		this.clock = clock;
	}

	/**
	 * Lists a project's domains in host order. Readable while the project is archived.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @return the labels
	 * @throws ApiException 404 {@code project_not_found}, 404 {@code minecraft_not_enabled}
	 */
	@Transactional(readOnly = true)
	public List<MinecraftDomainResponse> list(UUID userId, UUID projectId) {
		ProjectAccess access = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		MinecraftProjects.require(access.project());
		return domainRepository.listOfProject(projectId, PageRequest.of(0, MAX_DOMAINS_PER_PROJECT)).stream()
			.map(MinecraftDomainResponse::of).toList();
	}

	/**
	 * Reads one domain.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param domainId the label's ID
	 * @return the label
	 * @throws ApiException 404 {@code domain_not_found}, 404 {@code minecraft_not_enabled}
	 */
	@Transactional(readOnly = true)
	public MinecraftDomainResponse get(UUID userId, UUID projectId, UUID domainId) {
		ProjectAccess access = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		MinecraftProjects.require(access.project());
		return MinecraftDomainResponse.of(findDomain(projectId, domainId));
	}

	/**
	 * Adds a domain. The host is normalised the same way ingest normalises join hosts, so the listed value matches the
	 * hosts that arrive. The project row is locked so concurrent adds cannot pass the limit together.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param request the host and label
	 * @return the new domain
	 * @throws ApiException 400 {@code invalid_domain} for a value that is not a host name, 400 {@code reserved_domain}
	 *                      for a reserved word, 409 {@code domain_exists} when the host is already listed, 409
	 *                      {@code domain_limit_reached} when the project lists {@link #MAX_DOMAINS_PER_PROJECT} domains,
	 *                      409 {@code project_archived}, 403 {@code forbidden} without the settings permission
	 */
	@Transactional
	public MinecraftDomainResponse create(UUID userId, UUID projectId, MinecraftDomainRequest request) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_SETTINGS);
		MinecraftProjects.require(access.project());
		String host = normalizeHost(request.host());
		projectRepository.findByIdForUpdate(projectId);
		if (domainRepository.countOfProject(projectId) >= MAX_DOMAINS_PER_PROJECT) {
			throw new ApiException(HttpStatus.CONFLICT, "domain_limit_reached",
				"A project can list at most " + MAX_DOMAINS_PER_PROJECT + " domains. Remove one before adding another");
		}
		MinecraftDomainRow row = new MinecraftDomainRow(projectId, host, normalizeText(request.displayName()),
			normalizeText(request.notes()), clock.instant());
		try {
			domainRepository.saveAndFlush(row);
		} catch (DataIntegrityViolationException exception) {
			throw ConstraintViolations.conflictOrSelf(exception, DOMAIN_CONSTRAINT, "domain_exists",
				"This host is already listed");
		}
		auditService.record(AuditEvent.of(AuditAction.MINECRAFT_DOMAIN_CREATED).actor(userId)
			.org(access.project().getOrgId()).project(projectId)
			.target(AuditTargetType.MINECRAFT_DOMAIN, row.getId()).detail(AuditDetailKey.HOST, host));
		return MinecraftDomainResponse.of(row);
	}

	/**
	 * Changes a domain's host, display name and notes. Events from the old host are no longer recorded once the change is
	 * stored; history keeps the hosts it was recorded with.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param domainId the domain's ID
	 * @param request the revision read, the host, and the new name and notes
	 * @return the domain after the change
	 * @throws ApiException 400 {@code invalid_domain}, 400 {@code reserved_domain}, 404 {@code domain_not_found}, 409
	 *                      {@code domain_exists} when the new host is already listed, 409 {@code version_conflict} when
	 *                      the domain changed since it was read, 409 {@code project_archived}, 403 {@code forbidden}
	 */
	@Transactional
	public MinecraftDomainResponse update(UUID userId, UUID projectId, UUID domainId,
		MinecraftDomainUpdateRequest request) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_SETTINGS);
		MinecraftProjects.require(access.project());
		findDomain(projectId, domainId);
		String host = normalizeHost(request.host());
		int changed;
		try {
			changed = domainRepository.updateOfProject(projectId, domainId, request.expectedRevision(), host,
				normalizeText(request.displayName()), normalizeText(request.notes()), clock.instant());
		} catch (DataIntegrityViolationException exception) {
			throw ConstraintViolations.conflictOrSelf(exception, DOMAIN_CONSTRAINT, "domain_exists",
				"This host is already listed");
		}
		if (changed == 0) {
			throw versionConflict();
		}
		auditService.record(AuditEvent.of(AuditAction.MINECRAFT_DOMAIN_UPDATED).actor(userId)
			.org(access.project().getOrgId()).project(projectId)
			.target(AuditTargetType.MINECRAFT_DOMAIN, domainId).detail(AuditDetailKey.HOST, host));
		return MinecraftDomainResponse.of(findDomain(projectId, domainId));
	}

	/**
	 * Removes a domain. Joins from its host are no longer recorded; the history already stored is kept.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param domainId the domain's ID
	 * @param expectedRevision the revision the caller read
	 * @throws ApiException 404 {@code domain_not_found}, 409 {@code version_conflict}, 409 {@code project_archived},
	 *                      403 {@code forbidden}
	 */
	@Transactional
	public void delete(UUID userId, UUID projectId, UUID domainId, long expectedRevision) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_SETTINGS);
		MinecraftProjects.require(access.project());
		MinecraftDomainRow current = findDomain(projectId, domainId);
		if (domainRepository.deleteOfProject(projectId, domainId, expectedRevision) == 0) {
			throw versionConflict();
		}
		auditService.record(AuditEvent.of(AuditAction.MINECRAFT_DOMAIN_DELETED).actor(userId)
			.org(access.project().getOrgId()).project(projectId)
			.target(AuditTargetType.MINECRAFT_DOMAIN, domainId).detail(AuditDetailKey.HOST, current.getHost()));
	}

	private MinecraftDomainRow findDomain(UUID projectId, UUID domainId) {
		return domainRepository.findOfProject(projectId, domainId).orElseThrow(() -> new ApiException(
			HttpStatus.NOT_FOUND, "domain_not_found", "Domain not found"));
	}

	/**
	 * Normalises a host and refuses values that cannot name a host or that collide with a display word.
	 *
	 * @param value the host the caller sent
	 * @return the normalised host
	 * @throws ApiException 400 {@code invalid_domain} or 400 {@code reserved_domain}
	 */
	private static String normalizeHost(String value) {
		String host = DomainNames.normalize(value.strip()).orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
			"invalid_domain", "Enter a host name such as play.example.com"));
		if (RESERVED_HOSTS.contains(host)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "reserved_domain", "This name is reserved");
		}
		return host;
	}

	private static String normalizeText(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		return value.strip();
	}

	private static ApiException versionConflict() {
		return new ApiException(HttpStatus.CONFLICT, "version_conflict",
			"The domain changed since it was read. Reload it and try again");
	}
}

package cc.fascinated.prism.analytics.game.minecraft.server.service;

import cc.fascinated.prism.analytics.actor.service.maintenance.PartitionResolver;
import cc.fascinated.prism.analytics.game.minecraft.MinecraftProjects;
import cc.fascinated.prism.analytics.query.compiler.shared.server.ServerScopeResolver;
import cc.fascinated.prism.analytics.game.minecraft.server.dto.DeleteMinecraftServerRequest;
import cc.fascinated.prism.analytics.game.minecraft.server.dto.MinecraftServerRequest;
import cc.fascinated.prism.analytics.game.minecraft.server.dto.MinecraftServerRequest.ProxyLink;
import cc.fascinated.prism.analytics.game.minecraft.server.dto.MinecraftServerResponse;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerDeletionStage;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerDeletionState;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerId;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerRow;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftSoftware;
import cc.fascinated.prism.analytics.game.minecraft.server.repository.MinecraftServerRepository;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.persistence.ConstraintViolations;
import cc.fascinated.prism.common.validation.TextFormats;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditTargetType;
import cc.fascinated.prism.platform.audit.service.AuditService;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registers Minecraft servers and resolves the names a proxy uses for its backends to them. It is the only server lookup,
 * and the generic session core reaches it through {@link PartitionResolver}.
 */
@Service
public class MinecraftServerService implements PartitionResolver, ServerScopeResolver {

	/** The most servers a single list returns. */
	public static final int MAX_LISTED_SERVERS = 500;

	private static final String PROXY_LINK_CONSTRAINT = "minecraft_servers_project_id_proxy_id_proxy_backend_key";

	private final MinecraftServerRepository serverRepository;
	private final ApplicationEventPublisher eventPublisher;
	private final AccessService accessService;
	private final AuditService auditService;
	private final Clock clock;

	public MinecraftServerService(MinecraftServerRepository serverRepository, ApplicationEventPublisher eventPublisher,
		AccessService accessService, AuditService auditService, Clock clock) {
		this.serverRepository = serverRepository;
		this.eventPublisher = eventPublisher;
		this.accessService = accessService;
		this.auditService = auditService;
		this.clock = clock;
	}

	/**
	 * Resolves a proxy backend name to the registered server it belongs to. An ambiguous name, one shared by two servers
	 * of the project, resolves to nothing rather than to a guess, so the name stays unattributed.
	 *
	 * @param projectId the project the event was sent to
	 * @param backendName the backend name from the proxy event
	 * @return the server ID, or empty when no server or more than one server is linked to the name
	 */
	public Optional<UUID> resolveProxyBackend(UUID projectId, String backendName) {
		List<UUID> serverIds = serverRepository.findIdsByProxyBackend(projectId, backendName);
		return serverIds.size() == 1 ? Optional.of(serverIds.getFirst()) : Optional.empty();
	}

	/**
	 * Resolves several distinct proxy backend names of one project in one lookup. A name linked to no server or to two
	 * servers is left out, so it stays unattributed exactly as {@link #resolveProxyBackend} decides.
	 *
	 * @param projectId the project the events were sent to
	 * @param partitionNames the distinct backend names from the proxy events
	 * @return the unambiguous name-to-server mapping
	 */
	@Override
	public Map<String, UUID> resolvePartitions(UUID projectId, Collection<String> partitionNames) {
		if (partitionNames.isEmpty()) {
			return Map.of();
		}
		Map<String, UUID> resolved = new HashMap<>();
		Set<String> ambiguous = new HashSet<>();
		for (Object[] row : serverRepository.findProxyBackendIds(projectId, partitionNames)) {
			String name = (String) row[0];
			UUID serverId = (UUID) row[1];
			if (ambiguous.contains(name)) {
				continue;
			}
			UUID previous = resolved.putIfAbsent(name, serverId);
			if (previous != null && !previous.equals(serverId)) {
				resolved.remove(name);
				ambiguous.add(name);
			}
		}
		return Map.copyOf(resolved);
	}

	/**
	 * Lists the proxy backend name a server's events can carry besides its own ID: the name its proxy routes players to
	 * it by. The name counts only while it resolves to this server, so a name shared with another server counts for neither.
	 *
	 * @param projectId the project the query runs in
	 * @param serverId the server the query is scoped to
	 * @return the name, empty when the server has no link or the name is ambiguous; empty optional when the server is not
	 *         registered in the project
	 */
	@Override
	@Transactional(readOnly = true)
	public Optional<List<String>> alternateNames(UUID projectId, UUID serverId) {
		return serverRepository.findById(new MinecraftServerId(projectId, serverId)).map((row) -> {
			String backendName = row.getProxyBackend();
			boolean resolvesHere = backendName != null
				&& resolveProxyBackend(projectId, backendName).equals(Optional.of(serverId));
			return resolvesHere ? List.of(backendName) : List.of();
		});
	}

	/**
	 * Lists a project's active servers, or its archived ones, in name order. Readable while the project is archived.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param archived whether to list the archived servers
	 * @return the servers, at most {@link #MAX_LISTED_SERVERS}
	 * @throws ApiException 404 {@code project_not_found}, 404 {@code minecraft_not_enabled}
	 */
	@Transactional(readOnly = true)
	public List<MinecraftServerResponse> list(UUID userId, UUID projectId, boolean archived) {
		MinecraftProjects.requireView(accessService, userId, projectId);
		return serverRepository.listOfProject(projectId, archived, PageRequest.of(0, MAX_LISTED_SERVERS)).stream()
			.map(MinecraftServerResponse::of).toList();
	}

	/**
	 * Reads one server, archived or not.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @return the server
	 * @throws ApiException 404 {@code server_not_found}, 404 {@code minecraft_not_enabled}
	 */
	@Transactional(readOnly = true)
	public MinecraftServerResponse get(UUID userId, UUID projectId, UUID serverId) {
		MinecraftProjects.requireView(accessService, userId, projectId);
		return MinecraftServerResponse.of(findServer(projectId, serverId));
	}

	/**
	 * Registers a server, or refreshes its registration. Called by the server's plugin at startup, after a reload, after
	 * a name change and periodically; never per event. A backend may name the proxy it is reached through; a new or
	 * changed backend name republishes the player kind so its sessions rebuild. A different proxy ID alone does not,
	 * because several proxies can share the same backends and each registers them under the same name.
	 *
	 * @param projectId the project the key belongs to
	 * @param serverId the server's stable UUIDv7
	 * @param request the registration
	 * @return the server after the write
	 * @throws ApiException 400 {@code invalid_registration} for a value that is not allowed, 400
	 *                      {@code invalid_server_link} when the proxy is not a registered proxy of the project, 409
	 *                      {@code server_archived}, 409 {@code server_layer_conflict} when the ID belongs to a server
	 *                      of the other kind, 409 {@code proxy_link_taken} when another backend uses the same proxy name,
	 *                      409 {@code server_id_conflict} when another running installation uses the server ID
	 */
	@Transactional
	public MinecraftServerResponse register(UUID projectId, UUID serverId, MinecraftServerRequest request) {
		MinecraftSoftware software = MinecraftSoftware.fromWireName(request.software()).orElseThrow(
			() -> invalidRegistration("Software must be paper, folia, velocity or bungeecord"));
		if (!TextFormats.isUsableText(request.name())) {
			throw invalidRegistration("Name must be printable text");
		}
		if (!software.isProxy() && (request.gameVersion() == null || request.gameVersion().isBlank())) {
			throw invalidRegistration("Backends must send game_version");
		}
		ProxyLink link = request.proxy();
		if (link != null) {
			if (software.isProxy() || !TextFormats.isUsableText(link.backend())) {
				throw invalidLink();
			}
			requireRegisteredProxy(projectId, link.id());
		}
		MinecraftServerId id = new MinecraftServerId(projectId, serverId);
		Optional<MinecraftServerRow> existing = serverRepository.findById(id);
		existing.ifPresent((row) -> requireRegistrable(row, software));

		Instant now = clock.instant();
		boolean linkChanged = link != null && existing
			.map((row) -> !Objects.equals(row.getProxyBackend(), link.backend())).orElse(true);
		int written;
		try {
			written = serverRepository.register(projectId, serverId, request.name(), software.wireName(),
				request.pluginVersion(), request.gameVersion(), now, link == null ? null : link.id(),
				link == null ? null : link.backend(), MinecraftSoftware.proxyWireNames(), software.isProxy(),
				request.instanceId());
		} catch (DataIntegrityViolationException exception) {
			throw ConstraintViolations.conflictOrSelf(exception, PROXY_LINK_CONSTRAINT, "proxy_link_taken",
				"Another backend already uses this proxy name");
		}
		if (written == 0) {
			requireRegistrable(findServer(projectId, serverId), software);
			if (request.instanceId() != null) {
				throw new ApiException(HttpStatus.CONFLICT, "server_id_conflict",
					"Another running server uses this server ID. Give the copy a new ID");
			}
			throw ApiException.versionConflict("server");
		}
		if (linkChanged) {
			eventPublisher.publishEvent(new ProxyLinksChanged(projectId));
		}
		return MinecraftServerResponse.of(findServer(projectId, serverId));
	}

	/**
	 * Sets the display name independently of future plugin registrations.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param expectedRevision the revision the caller read
	 * @param name the new display name
	 * @throws ApiException 400 {@code invalid_server_name}, 404 {@code server_not_found}, 409 {@code server_deleted}
	 *                      or {@code version_conflict}
	 */
	@Transactional
	public MinecraftServerResponse rename(UUID userId, UUID projectId, UUID serverId, long expectedRevision, String name) {
		ProjectAccess access = MinecraftProjects.requireEdit(accessService, userId, projectId);
		requireNotDeleted(findServer(projectId, serverId));
		if (!TextFormats.isUsableText(name)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_server_name", "Name must be printable text");
		}
		String displayName = name.strip();
		if (serverRepository.rename(projectId, serverId, expectedRevision, displayName) == 0) {
			throw ApiException.versionConflict("server");
		}
		recordServer(AuditAction.MINECRAFT_SERVER_RENAMED, userId, access, serverId, displayName);
		return MinecraftServerResponse.of(findServer(projectId, serverId));
	}

	/**
	 * Saves the display order of a project's servers. Each listed server takes its index as its position. Servers that are
	 * not listed, such as archived ones, keep their position, and no server's revision changes.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param serverIds the server IDs in display order
	 * @throws ApiException 400 {@code invalid_server_order} when an ID is not a server of the project or appears twice, 403
	 *                      {@code forbidden}
	 */
	@Transactional
	public void reorder(UUID userId, UUID projectId, List<UUID> serverIds) {
		ProjectAccess access = MinecraftProjects.requireEdit(accessService, userId, projectId);
		Set<UUID> requestedIds = new HashSet<>(serverIds);
		Set<UUID> knownIds = new HashSet<>(serverRepository.findIdsByDeletionState(projectId,
			MinecraftServerDeletionState.ACTIVE));
		if (requestedIds.size() != serverIds.size() || !knownIds.containsAll(requestedIds)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_server_order",
				"List each server of this project once");
		}
		for (int position = 0; position < serverIds.size(); position++) {
			serverRepository.updatePosition(projectId, serverIds.get(position), position);
		}
		auditService.record(AuditEvent.of(AuditAction.MINECRAFT_SERVERS_REORDERED).actor(userId)
			.org(access.project().getOrgId()).project(access.project().getId()));
	}

	/**
	 * Archives a server. Its name and facts stay, but it leaves the active list and stops accepting registrations.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param expectedRevision the revision the caller read
	 * @return the archived server
	 * @throws ApiException 404 {@code server_not_found}, 409 {@code server_archived} when already archived, 409
	 *                      {@code version_conflict}, 409 {@code project_archived}, 403 {@code forbidden}
	 */
	@Transactional
	public MinecraftServerResponse archive(UUID userId, UUID projectId, UUID serverId, long expectedRevision) {
		ProjectAccess access = MinecraftProjects.requireEdit(accessService, userId, projectId);
		MinecraftServerRow current = findServer(projectId, serverId);
		requireNotDeleted(current);
		if (current.getArchivedAt() != null) {
			throw new ApiException(HttpStatus.CONFLICT, "server_archived", "This server is already archived");
		}
		if (serverRepository.archive(projectId, serverId, expectedRevision, clock.instant()) == 0) {
			throw ApiException.versionConflict("server");
		}
		recordServer(AuditAction.MINECRAFT_SERVER_ARCHIVED, userId, access, serverId, current.getName());
		return MinecraftServerResponse.of(findServer(projectId, serverId));
	}

	/**
	 * Restores an archived server so it accepts registrations and appears in the active list again.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param expectedRevision the revision the caller read
	 * @return the restored server
	 * @throws ApiException 404 {@code server_not_found}, 409 {@code server_not_archived}, 409 {@code version_conflict},
	 *                      409 {@code project_archived}, 403 {@code forbidden}
	 */
	@Transactional
	public MinecraftServerResponse restore(UUID userId, UUID projectId, UUID serverId, long expectedRevision) {
		ProjectAccess access = MinecraftProjects.requireEdit(accessService, userId, projectId);
		MinecraftServerRow current = findServer(projectId, serverId);
		requireNotDeleted(current);
		if (current.getArchivedAt() == null) {
			throw new ApiException(HttpStatus.CONFLICT, "server_not_archived", "This server is not archived");
		}
		if (serverRepository.restore(projectId, serverId, expectedRevision) == 0) {
			throw ApiException.versionConflict("server");
		}
		recordServer(AuditAction.MINECRAFT_SERVER_RESTORED, userId, access, serverId, current.getName());
		return MinecraftServerResponse.of(findServer(projectId, serverId));
	}

	/**
	 * Refuses any change to a server whose data is being deleted or has been. A tombstone is never restored or changed.
	 *
	 * @param row the stored server
	 * @throws ApiException 409 {@code server_deleted}
	 */
	private static void requireNotDeleted(MinecraftServerRow row) {
		if (row.getDeletionState() != MinecraftServerDeletionState.ACTIVE) {
			throw new ApiException(HttpStatus.CONFLICT, "server_deleted",
				"This server was deleted. Use a new server ID to add it again");
		}
	}

	private MinecraftServerRow findServer(UUID projectId, UUID serverId) {
		return serverRepository.findById(new MinecraftServerId(projectId, serverId)).orElseThrow(
			() -> new ApiException(HttpStatus.NOT_FOUND, "server_not_found", "Server not found"));
	}

	/**
	 * Refuses a registration of a server that is archived or belongs to the other kind of server.
	 *
	 * @param row the stored server
	 * @param software the software the registration declares
	 * @throws ApiException 409 {@code server_archived} or 409 {@code server_layer_conflict}
	 */
	private static void requireRegistrable(MinecraftServerRow row, MinecraftSoftware software) {
		requireNotDeleted(row);
		if (row.getArchivedAt() != null) {
			throw new ApiException(HttpStatus.CONFLICT, "server_archived",
				"This server is archived. Restore it before it registers again");
		}
		boolean storedAsProxy = MinecraftSoftware.fromWireName(row.getSoftware())
			.map(MinecraftSoftware::isProxy).orElse(false);
		if (storedAsProxy != software.isProxy()) {
			throw new ApiException(HttpStatus.CONFLICT, "server_layer_conflict",
				"This server ID belongs to a server of another kind. Use a new server ID");
		}
	}

	/**
	 * Requires the linked proxy to be an active proxy of the same project.
	 *
	 * @param projectId the project
	 * @param proxyId the proxy's server ID from the link
	 * @throws ApiException 400 {@code invalid_server_link}
	 */
	private void requireRegisteredProxy(UUID projectId, UUID proxyId) {
		boolean registeredProxy = serverRepository.findById(new MinecraftServerId(projectId, proxyId))
			.filter((row) -> row.getArchivedAt() == null)
			.flatMap((row) -> MinecraftSoftware.fromWireName(row.getSoftware()))
			.map(MinecraftSoftware::isProxy).orElse(false);
		if (!registeredProxy) {
			throw invalidLink();
		}
	}

	/**
	 * Deletes a server's raw events, votes and server metrics. The server becomes a tombstone at once, so ingest and
	 * registration refuse its ID from then on, and the data is removed by a background job that resumes after a restart.
	 * A request for a server that is already being deleted or was deleted returns it as it is, so repeated requests share
	 * one job.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param request the name and revision the caller read
	 * @return the server with its deletion progress and job ID, so the caller can queue the job
	 * @throws ApiException 404 {@code server_not_found}, 400 {@code server_name_mismatch}, 409 {@code version_conflict},
	 *                      409 {@code project_archived}, 403 {@code forbidden}
	 */
	@Transactional
	public MinecraftServerRow requestDeletion(UUID userId, UUID projectId, UUID serverId,
		DeleteMinecraftServerRequest request) {
		ProjectAccess access = MinecraftProjects.requireEdit(accessService, userId, projectId);
		MinecraftServerRow current = findServer(projectId, serverId);
		if (current.getDeletionState() != MinecraftServerDeletionState.ACTIVE) {
			return current;
		}
		if (!current.getName().equals(request.name())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "server_name_mismatch",
				"The name does not match this server");
		}
		UUID jobId = UUID.randomUUID();
		Instant now = clock.instant();
		int firstStageUnits = MinecraftServerDeletionService.unitCount(MinecraftServerDeletionStage.DRAINING_INGEST);
		if (serverRepository.markDeleting(projectId, serverId, request.expectedRevision(), request.name(), jobId, now,
			MinecraftServerDeletionState.DELETING, MinecraftServerDeletionState.ACTIVE,
			MinecraftServerDeletionStage.DRAINING_INGEST, firstStageUnits) == 0) {
			throw ApiException.versionConflict("server");
		}
		auditService.record(AuditEvent.of(AuditAction.MINECRAFT_SERVER_DELETION_REQUESTED).actor(userId)
			.org(access.project().getOrgId()).project(projectId)
			.target(AuditTargetType.MINECRAFT_SERVER, serverId));
		return findServer(projectId, serverId);
	}

	private void recordServer(AuditAction action, UUID userId, ProjectAccess access, UUID serverId, String name) {
		auditService.record(AuditEvent.of(action).actor(userId).org(access.project().getOrgId())
			.project(access.project().getId()).target(AuditTargetType.MINECRAFT_SERVER, serverId)
			.detail(AuditDetailKey.NAME, name));
	}

	private static ApiException invalidRegistration(String detail) {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_registration", detail);
	}

	private static ApiException invalidLink() {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_server_link",
			"The proxy must be an active proxy of this project");
	}
}

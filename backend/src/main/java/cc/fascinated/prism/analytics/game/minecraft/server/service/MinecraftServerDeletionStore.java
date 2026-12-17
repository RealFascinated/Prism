package cc.fascinated.prism.analytics.game.minecraft.server.service;

import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerDeletionStage;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerDeletionState;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerId;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerRow;
import cc.fascinated.prism.analytics.game.minecraft.server.repository.MinecraftServerRepository;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditTargetType;
import cc.fascinated.prism.platform.audit.service.AuditService;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores the progress of a server deletion in short transactions, so the job never holds a database transaction while
 * ClickHouse works. Every write names the job that owns the deletion, so a job that lost its claim cannot move the
 * server on.
 */
@Service
public class MinecraftServerDeletionStore {

	private final MinecraftServerRepository serverRepository;
	private final ProjectRepository projectRepository;
	private final AuditService auditService;

	public MinecraftServerDeletionStore(MinecraftServerRepository serverRepository, ProjectRepository projectRepository,
		AuditService auditService) {
		this.serverRepository = serverRepository;
		this.projectRepository = projectRepository;
		this.auditService = auditService;
	}

	/**
	 * Reads the server when the given job still owns its deletion.
	 *
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param jobId the job's ID
	 * @return the server, or empty when it is gone or no longer being deleted by this job
	 */
	@Transactional(readOnly = true)
	public Optional<MinecraftServerRow> findRunningDeletion(UUID projectId, UUID serverId, UUID jobId) {
		return serverRepository.findById(new MinecraftServerId(projectId, serverId))
			.filter((row) -> row.getDeletionState() == MinecraftServerDeletionState.DELETING
				&& jobId.equals(row.getDeletionJobId()));
	}

	/**
	 * Stores the stage the job is in and how many of its units are done.
	 *
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param jobId the job's ID
	 * @param stage the stage
	 * @param completedUnits the units of the stage that are done
	 * @param totalUnits the units of the stage
	 * @return {@code false} when the job no longer owns the deletion
	 */
	@Transactional
	public boolean saveProgress(UUID projectId, UUID serverId, UUID jobId, MinecraftServerDeletionStage stage,
		int completedUnits, int totalUnits) {
		return serverRepository.saveProgress(projectId, serverId, jobId, stage, completedUnits, totalUnits,
			MinecraftServerDeletionState.DELETING) == 1;
	}

	/**
	 * Stores the code of the error that stopped the job.
	 *
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param jobId the job's ID
	 * @param errorCode the stable code of the error
	 */
	@Transactional
	public void recordFailure(UUID projectId, UUID serverId, UUID jobId, String errorCode) {
		serverRepository.recordDeletionError(projectId, serverId, jobId, errorCode, MinecraftServerDeletionState.DELETING);
	}

	/**
	 * Turns the server into a tombstone and audits the completion. The audit event carries no server name.
	 *
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param jobId the job's ID
	 * @param now the time the deletion completed
	 * @return {@code false} when the job no longer owns the deletion
	 */
	@Transactional
	public boolean complete(UUID projectId, UUID serverId, UUID jobId, Instant now) {
		if (serverRepository.markDeleted(projectId, serverId, jobId, now, MinecraftServerDeletionState.DELETED,
			MinecraftServerDeletionState.DELETING) == 0) {
			return false;
		}
		ProjectRow project = projectRepository.findById(projectId).orElseThrow();
		auditService.record(AuditEvent.of(AuditAction.MINECRAFT_SERVER_DELETED).org(project.getOrgId())
			.project(projectId).target(AuditTargetType.MINECRAFT_SERVER, serverId));
		return true;
	}
}

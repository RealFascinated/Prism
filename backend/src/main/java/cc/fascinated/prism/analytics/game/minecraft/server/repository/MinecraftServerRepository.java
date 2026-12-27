package cc.fascinated.prism.analytics.game.minecraft.server.repository;

import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerDeletionStage;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerDeletionState;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerId;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerRow;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Reads and writes {@code minecraft_servers}. Every query is scoped by project, so a name is only ever matched inside the
 * project that sent it.
 */
public interface MinecraftServerRepository extends JpaRepository<MinecraftServerRow, MinecraftServerId> {

	/**
	 * Lists the IDs of a project's servers linked to a proxy backend name. Archived servers are included so that their
	 * history stays attributed.
	 *
	 * @param projectId the project
	 * @param proxyBackend the backend name the proxy uses
	 * @return the matching server IDs, empty when none is linked to the name
	 */
	@Query("SELECT s.id.id FROM MinecraftServerRow s WHERE s.id.projectId = :projectId AND s.proxyBackend = :proxyBackend")
	List<UUID> findIdsByProxyBackend(@Param("projectId") UUID projectId, @Param("proxyBackend") String proxyBackend);

	/**
	 * Lists the linked server IDs of several proxy backend names of a project in one query. A name is included once for
	 * each server that links to it, so callers keep only names with exactly one row. Archived servers are included so that
	 * their history stays attributed.
	 *
	 * @param projectId the project
	 * @param proxyBackends the backend names the proxy uses
	 * @return one {@code [proxyBackend, serverId]} row per server linked to each requested name
	 */
	@Query("SELECT s.proxyBackend, s.id.id FROM MinecraftServerRow s WHERE s.id.projectId = :projectId "
		+ "AND s.proxyBackend IN :proxyBackends")
	List<Object[]> findProxyBackendIds(@Param("projectId") UUID projectId,
		@Param("proxyBackends") Collection<String> proxyBackends);

	/**
	 * Returns the servers among the given IDs that ingest checks, in one lookup. Ingest needs the archive and deletion
	 * state of each, so an ID that is absent from the result is not a server of the project.
	 *
	 * @param projectId the project
	 * @param serverIds the server IDs to check
	 * @return the matching servers, a subset of the given IDs
	 */
	@Query("SELECT s FROM MinecraftServerRow s WHERE s.id.projectId = :projectId AND s.id.id IN :serverIds")
	List<MinecraftServerRow> findIngestStates(@Param("projectId") UUID projectId,
		@Param("serverIds") Collection<UUID> serverIds);

	/**
	 * Lists a project's servers in their saved order, either the active ones or the archived ones. Ties in position fall
	 * back to name order.
	 *
	 * @param projectId the project
	 * @param archived whether to list the archived servers instead of the active ones
	 * @param pageable the bound on the number of servers returned
	 * @return the servers, at most the page size
	 */
	@Query("SELECT s FROM MinecraftServerRow s WHERE s.id.projectId = :projectId "
		+ "AND ((:archived = true AND s.archivedAt IS NOT NULL) OR (:archived = false AND s.archivedAt IS NULL)) "
		+ "ORDER BY s.position, s.name, s.id.id")
	List<MinecraftServerRow> listOfProject(@Param("projectId") UUID projectId, @Param("archived") boolean archived,
		Pageable pageable);

	/**
	 * Lists the IDs of a project's servers in the given deletion state, archived ones included.
	 *
	 * @param projectId the project
	 * @param deletionState the deletion state to match
	 * @return the matching server IDs
	 */
	@Query("SELECT s.id.id FROM MinecraftServerRow s WHERE s.id.projectId = :projectId AND s.deletionState = :deletionState")
	List<UUID> findIdsByDeletionState(@Param("projectId") UUID projectId,
		@Param("deletionState") MinecraftServerDeletionState deletionState);

	/**
	 * Sets the saved order position of one server. The revision is not changed, so a reorder does not invalidate edits
	 * that were read before it.
	 *
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param position the zero-based position in the saved order
	 * @return 1 when the server was updated, 0 when it does not exist in the project
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE MinecraftServerRow s SET s.position = :position "
		+ "WHERE s.id.projectId = :projectId AND s.id.id = :serverId")
	int updatePosition(@Param("projectId") UUID projectId, @Param("serverId") UUID serverId,
		@Param("position") int position);

	/**
	 * Registers a server, or refreshes a known one, in one statement. A new server is stored with the server clock as its
	 * first and last seen time. A known server keeps its first-seen time and its archive state, its last-seen time only
	 * moves forward, and its proxy link is kept when the registration sends none. A new instance ID replaces the stored one,
	 * and the last eight replaced instances are refused from then on.
	 *
	 * @param projectId the project
	 * @param serverId the server's stable ID
	 * @param name the display name
	 * @param software the software's wire name
	 * @param pluginVersion the plugin version
	 * @param gameVersion the game version, or {@code null}
	 * @param now the server time of the registration
	 * @param proxyId the proxy's server ID, or {@code null} when the registration sends no link
	 * @param proxyBackend the backend name the proxy uses, or {@code null} with {@code proxyId}
	 * @param proxySoftware the wire names of the proxy software; a known server only updates when its layer matches
	 *                      the new registration's layer
	 * @param proxy whether the new registration is a proxy
	 * @param instanceId the ID of the registering process, or {@code null} when it sends none
	 * @return 1 when the row was written, 0 when the server is archived, deleted or changes layer, or the instance was
	 *         replaced by a newer one
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = """
		INSERT INTO minecraft_servers (project_id, id, name, software, plugin_version, game_version, first_seen,
			last_seen, revision, proxy_id, proxy_backend, instance_id, position)
		VALUES (:projectId, :serverId, :name, :software, :pluginVersion, :gameVersion, :now, :now, 1, :proxyId,
			:proxyBackend, :instanceId,
			(SELECT COALESCE(MAX(existing.position) + 1, 0) FROM minecraft_servers existing
				WHERE existing.project_id = :projectId))
		ON CONFLICT (project_id, id) DO UPDATE SET
			name = CASE WHEN minecraft_servers.name_overridden THEN minecraft_servers.name ELSE EXCLUDED.name END,
			software = EXCLUDED.software,
			plugin_version = EXCLUDED.plugin_version,
			game_version = EXCLUDED.game_version,
			last_seen = GREATEST(minecraft_servers.last_seen, EXCLUDED.last_seen),
			proxy_id = COALESCE(EXCLUDED.proxy_id, minecraft_servers.proxy_id),
			proxy_backend = COALESCE(EXCLUDED.proxy_backend, minecraft_servers.proxy_backend),
			instance_id = COALESCE(EXCLUDED.instance_id, minecraft_servers.instance_id),
			superseded_instance_ids = CASE
				WHEN EXCLUDED.instance_id <> minecraft_servers.instance_id THEN trim_array(
					array_prepend(minecraft_servers.instance_id, minecraft_servers.superseded_instance_ids),
					GREATEST(cardinality(minecraft_servers.superseded_instance_ids) - 7, 0))
				ELSE minecraft_servers.superseded_instance_ids
			END
		WHERE minecraft_servers.archived_at IS NULL
			AND minecraft_servers.deletion_state = 'ACTIVE'
			AND (minecraft_servers.software IN (:proxySoftware)) = :proxy
			AND COALESCE(EXCLUDED.instance_id = ANY(minecraft_servers.superseded_instance_ids), false) = false
		""", nativeQuery = true)
	int register(@Param("projectId") UUID projectId, @Param("serverId") UUID serverId, @Param("name") String name,
		@Param("software") String software, @Param("pluginVersion") String pluginVersion,
		@Param("gameVersion") String gameVersion, @Param("now") Instant now, @Param("proxyId") UUID proxyId,
		@Param("proxyBackend") String proxyBackend, @Param("proxySoftware") Collection<String> proxySoftware,
		@Param("proxy") boolean proxy, @Param("instanceId") UUID instanceId);

	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = """
		UPDATE minecraft_servers SET name = :name, name_overridden = true, revision = revision + 1
		WHERE project_id = :projectId AND id = :serverId AND revision = :expectedRevision AND deletion_state = 'ACTIVE'
		""", nativeQuery = true)
	int rename(@Param("projectId") UUID projectId, @Param("serverId") UUID serverId,
		@Param("expectedRevision") long expectedRevision, @Param("name") String name);

	/**
	 * Archives a server, only when it is active and still at the expected revision. Its names and facts stay.
	 *
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param expectedRevision the revision the caller read
	 * @return 1 when the server was archived, 0 otherwise
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE MinecraftServerRow s SET s.archivedAt = :now, s.revision = s.revision + 1 "
		+ "WHERE s.id.projectId = :projectId AND s.id.id = :serverId AND s.revision = :expectedRevision "
		+ "AND s.archivedAt IS NULL")
	int archive(@Param("projectId") UUID projectId, @Param("serverId") UUID serverId,
		@Param("expectedRevision") long expectedRevision, @Param("now") Instant now);

	/**
	 * Marks an active server as deleting, only when it is still at the expected revision and name. The row takes the job's
	 * ID and its first stage, and the revision moves so that readers of the old revision are refused.
	 *
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param expectedRevision the revision the caller read
	 * @param expectedName the name the caller read
	 * @param jobId the ID of the job that will delete the server
	 * @param now the time the deletion was requested
	 * @param firstStage the stage the job starts at
	 * @param totalUnits the number of units in the first stage
	 * @return 1 when the server was marked, 0 otherwise
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE MinecraftServerRow s SET s.deletionState = :deleting, s.deletionStage = :firstStage, "
		+ "s.deletionJobId = :jobId, s.deletionRequestedAt = :now, s.completedUnits = 0, s.totalUnits = :totalUnits, "
		+ "s.revision = s.revision + 1 "
		+ "WHERE s.id.projectId = :projectId AND s.id.id = :serverId AND s.revision = :expectedRevision "
		+ "AND s.name = :expectedName AND s.deletionState = :active")
	int markDeleting(@Param("projectId") UUID projectId, @Param("serverId") UUID serverId,
		@Param("expectedRevision") long expectedRevision, @Param("expectedName") String expectedName,
		@Param("jobId") UUID jobId, @Param("now") Instant now, @Param("deleting") MinecraftServerDeletionState deleting,
		@Param("active") MinecraftServerDeletionState active, @Param("firstStage") MinecraftServerDeletionStage firstStage,
		@Param("totalUnits") int totalUnits);

	/**
	 * Stores the job's stage and unit progress. Only the job that owns the deletion can write it, so a stale job cannot
	 * move a server on.
	 *
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param jobId the job that owns the deletion
	 * @param stage the stage the job is in
	 * @param completedUnits the units of the stage that are done
	 * @param totalUnits the units of the stage
	 * @return 1 when the progress was stored, 0 when the job no longer owns the deletion
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE MinecraftServerRow s SET s.deletionStage = :stage, s.completedUnits = :completedUnits, "
		+ "s.totalUnits = :totalUnits, s.lastErrorCode = NULL "
		+ "WHERE s.id.projectId = :projectId AND s.id.id = :serverId AND s.deletionJobId = :jobId "
		+ "AND s.deletionState = :deleting")
	int saveProgress(@Param("projectId") UUID projectId, @Param("serverId") UUID serverId, @Param("jobId") UUID jobId,
		@Param("stage") MinecraftServerDeletionStage stage, @Param("completedUnits") int completedUnits,
		@Param("totalUnits") int totalUnits, @Param("deleting") MinecraftServerDeletionState deleting);

	/**
	 * Stores the code of the error that stopped the job, so the caller can see why the deletion is waiting.
	 *
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param jobId the job that owns the deletion
	 * @param errorCode the stable code of the error
	 * @param deleting the state a deletion in progress has
	 * @return 1 when the code was stored, 0 when the job no longer owns the deletion
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE MinecraftServerRow s SET s.lastErrorCode = :errorCode "
		+ "WHERE s.id.projectId = :projectId AND s.id.id = :serverId AND s.deletionJobId = :jobId "
		+ "AND s.deletionState = :deleting")
	int recordDeletionError(@Param("projectId") UUID projectId, @Param("serverId") UUID serverId,
		@Param("jobId") UUID jobId, @Param("errorCode") String errorCode,
		@Param("deleting") MinecraftServerDeletionState deleting);

	/**
	 * Turns a deletion in progress into a tombstone, only for the job that owns it.
	 *
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param jobId the job that owns the deletion
	 * @param now the time the deletion completed
	 * @param deleted the state of a finished deletion
	 * @param deleting the state a deletion in progress has
	 * @return 1 when the server was marked deleted, 0 when the job no longer owns the deletion
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE MinecraftServerRow s SET s.deletionState = :deleted, s.deletedAt = :now, s.lastErrorCode = NULL "
		+ "WHERE s.id.projectId = :projectId AND s.id.id = :serverId AND s.deletionJobId = :jobId "
		+ "AND s.deletionState = :deleting")
	int markDeleted(@Param("projectId") UUID projectId, @Param("serverId") UUID serverId, @Param("jobId") UUID jobId,
		@Param("now") Instant now, @Param("deleted") MinecraftServerDeletionState deleted,
		@Param("deleting") MinecraftServerDeletionState deleting);

	/**
	 * Restores an archived server, only when it is still at the expected revision.
	 *
	 * @param projectId the project
	 * @param serverId the server's ID
	 * @param expectedRevision the revision the caller read
	 * @return 1 when the server was restored, 0 otherwise
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE MinecraftServerRow s SET s.archivedAt = NULL, s.revision = s.revision + 1 "
		+ "WHERE s.id.projectId = :projectId AND s.id.id = :serverId AND s.revision = :expectedRevision "
		+ "AND s.archivedAt IS NOT NULL")
	int restore(@Param("projectId") UUID projectId, @Param("serverId") UUID serverId,
		@Param("expectedRevision") long expectedRevision);
}

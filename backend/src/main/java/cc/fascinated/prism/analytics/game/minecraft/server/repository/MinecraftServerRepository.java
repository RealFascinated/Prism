package cc.fascinated.prism.analytics.game.minecraft.server.repository;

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
	 * Lists the proxy backend names that exactly one server of the project links to. These are the names a proxy event
	 * resolves; a name shared by two servers is ambiguous and is left out.
	 *
	 * @param projectId the project
	 * @return the resolvable backend names, possibly empty
	 */
	@Query("SELECT s.proxyBackend FROM MinecraftServerRow s WHERE s.id.projectId = :projectId AND s.proxyBackend IS NOT NULL "
		+ "GROUP BY s.proxyBackend HAVING COUNT(s) = 1")
	List<String> findResolvableProxyBackends(@Param("projectId") UUID projectId);

	/**
	 * Lists the IDs of every server of the project, archived ones included.
	 *
	 * @param projectId the project
	 * @return the server IDs
	 */
	@Query("SELECT s.id.id FROM MinecraftServerRow s WHERE s.id.projectId = :projectId")
	List<UUID> findIdsOfProject(@Param("projectId") UUID projectId);

	/**
	 * Returns the IDs among the given ones that name an active server of the project, in one lookup.
	 *
	 * @param projectId the project
	 * @param serverIds the server IDs to check
	 * @return the IDs of the active servers, a subset of {@code serverIds}
	 */
	@Query("SELECT s.id.id FROM MinecraftServerRow s WHERE s.id.projectId = :projectId AND s.id.id IN :serverIds "
		+ "AND s.archivedAt IS NULL")
	List<UUID> findActiveIds(@Param("projectId") UUID projectId, @Param("serverIds") Collection<UUID> serverIds);

	/**
	 * Lists a project's servers in name order, either the active ones or the archived ones.
	 *
	 * @param projectId the project
	 * @param archived whether to list the archived servers instead of the active ones
	 * @param pageable the bound on the number of servers returned
	 * @return the servers, at most the page size
	 */
	@Query("SELECT s FROM MinecraftServerRow s WHERE s.id.projectId = :projectId "
		+ "AND ((:archived = true AND s.archivedAt IS NOT NULL) OR (:archived = false AND s.archivedAt IS NULL)) "
		+ "ORDER BY s.name, s.id.id")
	List<MinecraftServerRow> listOfProject(@Param("projectId") UUID projectId, @Param("archived") boolean archived,
		Pageable pageable);

	/**
	 * Registers a server, or refreshes a known one, in one statement. A new server is stored with the server clock as its
	 * first and last seen time. A known server keeps its first-seen time and its archive state, its last-seen time only
	 * moves forward, and its proxy link is kept when the registration sends none.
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
	 * @return 1 when the row was written, 0 when the server is archived or changes layer
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = """
		INSERT INTO minecraft_servers (project_id, id, name, software, plugin_version, game_version, first_seen,
			last_seen, revision, proxy_id, proxy_backend)
		VALUES (:projectId, :serverId, :name, :software, :pluginVersion, :gameVersion, :now, :now, 1, :proxyId,
			:proxyBackend)
		ON CONFLICT (project_id, id) DO UPDATE SET
			name = EXCLUDED.name,
			software = EXCLUDED.software,
			plugin_version = EXCLUDED.plugin_version,
			game_version = EXCLUDED.game_version,
			last_seen = GREATEST(minecraft_servers.last_seen, EXCLUDED.last_seen),
			proxy_id = COALESCE(EXCLUDED.proxy_id, minecraft_servers.proxy_id),
			proxy_backend = COALESCE(EXCLUDED.proxy_backend, minecraft_servers.proxy_backend)
		WHERE minecraft_servers.archived_at IS NULL
			AND (minecraft_servers.software IN (:proxySoftware)) = :proxy
		""", nativeQuery = true)
	int register(@Param("projectId") UUID projectId, @Param("serverId") UUID serverId, @Param("name") String name,
		@Param("software") String software, @Param("pluginVersion") String pluginVersion,
		@Param("gameVersion") String gameVersion, @Param("now") Instant now, @Param("proxyId") UUID proxyId,
		@Param("proxyBackend") String proxyBackend, @Param("proxySoftware") Collection<String> proxySoftware,
		@Param("proxy") boolean proxy);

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
